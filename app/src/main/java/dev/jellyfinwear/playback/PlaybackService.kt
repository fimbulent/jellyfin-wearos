package dev.jellyfinwear.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.jellyfinwear.JellyfinWearApp
import dev.jellyfinwear.data.jellyfin.PlaybackReporter
import dev.jellyfinwear.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** How often to report position to the server while playing. */
private const val PROGRESS_INTERVAL_MS = 10_000L

/**
 * Media3 [MediaLibraryService].
 *
 * A `MediaLibraryService` rather than a bare `MediaSessionService` so the Wear system
 * media UI, the watch-face chip and Bluetooth transport controls all work — the archived
 * prototype this project replaces used a hand-rolled bound Service with no MediaSession
 * and therefore had none of that.
 */
@UnstableApi
class PlaybackService : MediaLibraryService() {

  private lateinit var player: ExoPlayer
  private lateinit var session: MediaLibrarySession
  private lateinit var queueBuilder: QueueBuilder
  private lateinit var reporter: PlaybackReporter

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private var progressJob: Job? = null
  private var reportedTrackId: String? = null
  /** Position of the outgoing track, captured before the player advances. */
  private var lastKnownPositionMs: Long = 0
  /** Mirrors the streaming-quality setting so playback reporting can label direct play. */
  @Volatile private var streamFormatIsTranscoded: Boolean = true
  /** Mirrors the "require headphones" setting for [HeadphoneGatePlayer]. */
  @Volatile private var requireHeadphones: Boolean = true

  override fun onCreate() {
    super.onCreate()
    val container = (application as JellyfinWearApp).container
    queueBuilder = QueueBuilder(container.library, container.settings)
    reporter = PlaybackReporter(container.jellyfin)

    val httpFactory = OkHttpDataSource.Factory(container.okHttpClient)
    // DefaultDataSource wraps the HTTP factory so file:// URIs (downloads) resolve too.
    val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)

    player = ExoPlayer.Builder(this)
      .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
      .setAudioAttributes(
        AudioAttributes.Builder()
          .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
          .setUsage(C.USAGE_MEDIA)
          .build(),
        /* handleAudioFocus = */ true,
      )
      // Pause instead of blaring from the watch speaker when earbuds disconnect.
      .setHandleAudioBecomingNoisy(true)
      // Keep the radio up while streaming with the screen off; harmless for local files.
      .setWakeMode(C.WAKE_MODE_NETWORK)
      .build()

    player.addListener(PlayerReportingListener())

    scope.launch {
      container.settings.streamFormat.collect { streamFormatIsTranscoded = it.isTranscoded }
    }
    scope.launch {
      container.settings.requireHeadphones.collect { requireHeadphones = it }
    }

    val openApp = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // The session is built over the gate, not the raw player, so the notification, the
    // watch-face chip and Bluetooth controls are covered too — not just the app's own UI.
    val gatedPlayer = HeadphoneGatePlayer(player) {
      AudioOutput.playbackBlocked(this, requireHeadphones)
    }

    session = MediaLibrarySession.Builder(this, gatedPlayer, LibrarySessionCallback())
      .setSessionActivity(openApp)
      .build()

    setMediaNotificationProvider(WearMediaNotificationProvider(this))
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

  override fun onTaskRemoved(rootIntent: Intent?) {
    // Swiping the app away should not kill music that is still playing.
    if (!player.isPlaying) stopSelf()
  }

  override fun onDestroy() {
    progressJob?.cancel()
    scope.cancel()
    session.release()
    player.release()
    super.onDestroy()
  }

  /**
   * Resolves the media ids a controller sends into real URIs.
   *
   * Controllers cannot pass URIs across the binder — `localConfiguration` is stripped —
   * so this callback is the only place a queue can actually be made playable.
   */
  private inner class LibrarySessionCallback : MediaLibrarySession.Callback {

    override fun onAddMediaItems(
      mediaSession: MediaSession,
      controller: MediaSession.ControllerInfo,
      mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = scope.future {
      queueBuilder.resolve(mediaItems.map { it.mediaId }).toMutableList()
    }

    override fun onSetMediaItems(
      mediaSession: MediaSession,
      controller: MediaSession.ControllerInfo,
      mediaItems: MutableList<MediaItem>,
      startIndex: Int,
      startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
      val resolved = queueBuilder.resolve(mediaItems.map { it.mediaId }).toMutableList()
      // resolve() drops ids it cannot turn into a URI, so the caller's index can fall off
      // the end — ExoPlayer throws IllegalSeekPositionException for that.
      val safeIndex = if (resolved.isEmpty()) 0 else startIndex.coerceIn(0, resolved.lastIndex)
      // Fill in a resume position only when the caller did not ask for one, so an
      // explicit seek — including a deliberate restart from zero — is never overridden.
      val start = if (startPositionMs > 0) {
        startPositionMs
      } else {
        resolved.getOrNull(safeIndex)?.mediaId?.let { queueBuilder.resumePositionMs(it) } ?: 0L
      }
      MediaSession.MediaItemsWithStartPosition(resolved, safeIndex, start)
    }

    override fun onCustomCommand(
      session: MediaSession,
      controller: MediaSession.ControllerInfo,
      customCommand: androidx.media3.session.SessionCommand,
      args: android.os.Bundle,
    ): ListenableFuture<SessionResult> =
      Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
  }

  /** Mirrors playback state to the Jellyfin server. Failures never affect playback. */
  private inner class PlayerReportingListener : Player.Listener {

    override fun onPositionDiscontinuity(
      oldPosition: Player.PositionInfo,
      newPosition: Player.PositionInfo,
      reason: Int,
    ) {
      // Capture where the outgoing track actually stopped. Reading currentPosition in
      // onMediaItemTransition is too late — the player has already moved to the new item,
      // so every track would report a stop position of ~0 and break resume points.
      lastKnownPositionMs = oldPosition.positionMs
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
      val previous = reportedTrackId
      if (previous != null) {
        val position = lastKnownPositionMs
        scope.launch { reporter.stopped(previous, position) }
      }
      reportedTrackId = mediaItem?.mediaId
      reportedTrackId?.let { id ->
        scope.launch { reporter.started(id, player.currentPosition, transcoded = isTranscoding()) }
      }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
      if (isPlaying) startProgressReporting() else stopProgressReporting()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
      if (playbackState == Player.STATE_ENDED) {
        reportedTrackId?.let { id ->
          val position = player.currentPosition
          scope.launch { reporter.stopped(id, position) }
        }
        reportedTrackId = null
      }
    }
  }

  /**
   * Local files are direct play, and so is streaming at Original quality — that uses the
   * static endpoint, which serves the untouched file. Only a transcoding format streamed
   * over the network is genuinely a transcode; reporting otherwise makes the Jellyfin
   * dashboard show transcodes that are not happening.
   */
  private fun isTranscoding(): Boolean {
    val uri = player.currentMediaItem?.localConfiguration?.uri ?: return false
    if (uri.scheme == "file") return false
    return streamFormatIsTranscoded
  }

  private fun startProgressReporting() {
    progressJob?.cancel()
    progressJob = scope.launch {
      while (isActive) {
        delay(PROGRESS_INTERVAL_MS)
        val id = reportedTrackId ?: continue
        reporter.progress(id, player.currentPosition, paused = !player.isPlaying, transcoded = isTranscoding())
      }
    }
  }

  private fun stopProgressReporting() {
    progressJob?.cancel()
    progressJob = null
    val id = reportedTrackId ?: return
    val position = player.currentPosition
    scope.launch { reporter.progress(id, position, paused = true, transcoded = isTranscoding()) }
  }
}
