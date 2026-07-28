package dev.jellyfinwear.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Everything the UI needs to render the player, flattened out of [Player]. */
data class PlaybackState(
  val connected: Boolean = false,
  val isPlaying: Boolean = false,
  val isBuffering: Boolean = false,
  val mediaId: String? = null,
  val title: String? = null,
  val artist: String? = null,
  val artworkUri: String? = null,
  val positionMs: Long = 0,
  val durationMs: Long = 0,
  val hasNext: Boolean = false,
  val hasPrevious: Boolean = false,
  val queueSize: Int = 0,
  val error: String? = null,
)

/**
 * The UI's handle on [PlaybackService].
 *
 * Owned by the AppContainer and kept connected for the process lifetime, so navigating
 * between screens doesn't tear down and rebuild the controller.
 */
@UnstableApi
class PlaybackConnection(private val context: Context) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private var controller: MediaController? = null
  private var positionJob: Job? = null

  private val _state = MutableStateFlow(PlaybackState())
  val state: StateFlow<PlaybackState> = _state.asStateFlow()

  private val connectLock = Mutex()

  fun connect() {
    if (controller != null) return
    scope.launch {
      // The guard has to be inside the lock: buildAsync() suspends, so checking
      // `controller` before it lets two callers (the LaunchedEffect and a play() tap
      // during service start-up) each build a controller. The orphan keeps its listener
      // and its binding, so the service can never stop and both push into _state.
      connectLock.withLock {
        if (controller != null) return@launch
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val newController = runCatching {
          MediaController.Builder(context, token).buildAsync().await()
        }.getOrNull() ?: return@launch

        newController.addListener(object : Player.Listener {
          override fun onEvents(player: Player, events: Player.Events) = pushState()
        })
        controller = newController
        pushState()
      }
    }
  }

  /**
   * Replaces the queue and starts playing at [startIndex].
   *
   * Only ids are sent: a controller cannot carry URIs across the binder, so the service
   * resolves them (see [PlaybackService.LibrarySessionCallback]).
   */
  fun play(trackIds: List<String>, startIndex: Int = 0) {
    if (trackIds.isEmpty()) return
    scope.launch {
      val ctrl = awaitController()
      if (ctrl == null) {
        // Surface it rather than leaving the user on a silent "Nothing playing" screen.
        _state.value = _state.value.copy(connected = false, error = "Couldn't start playback")
        return@launch
      }
      ctrl.setMediaItems(
        trackIds.map { MediaItem.Builder().setMediaId(it).build() },
        startIndex.coerceIn(0, trackIds.lastIndex),
        0L,
      )
      ctrl.prepare()
      ctrl.play()
    }
  }

  /**
   * Waits for the controller, starting a connection if none is in flight. Starting the
   * service process on a watch is slow enough that a tap can easily land first.
   */
  private suspend fun awaitController(): MediaController? {
    controller?.let { return it }
    connect()
    repeat(50) {
      delay(100)
      controller?.let { return it }
    }
    return null
  }

  fun togglePlayPause() {
    val ctrl = controller ?: return
    if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
  }

  fun next() = controller?.seekToNextMediaItem()
  fun previous() = controller?.seekToPreviousMediaItem()
  fun seekTo(positionMs: Long) = controller?.seekTo(positionMs)

  /**
   * Ticks the position only while audio is actually playing. Previously this polled twice
   * a second for the entire process lifetime — a permanent main-looper wakeup on a watch,
   * with nothing playing and the UI gone.
   */
  private fun syncPositionUpdates(isPlaying: Boolean) {
    if (isPlaying) {
      if (positionJob?.isActive == true) return
      positionJob = scope.launch {
        while (isActive && controller?.isPlaying == true) {
          delay(500)
          pushState()
        }
      }
    } else {
      positionJob?.cancel()
      positionJob = null
    }
  }

  private fun pushState() {
    val ctrl = controller
    if (ctrl == null) {
      _state.value = PlaybackState()
      return
    }
    val metadata = ctrl.mediaMetadata
    _state.value = PlaybackState(
      connected = true,
      isPlaying = ctrl.isPlaying,
      isBuffering = ctrl.playbackState == Player.STATE_BUFFERING,
      mediaId = ctrl.currentMediaItem?.mediaId,
      title = metadata.title?.toString(),
      artist = metadata.artist?.toString(),
      artworkUri = metadata.artworkUri?.toString(),
      positionMs = ctrl.currentPosition.coerceAtLeast(0),
      // Duration is C.TIME_UNSET until the source is prepared.
      durationMs = ctrl.duration.takeIf { it > 0 } ?: 0,
      hasNext = ctrl.hasNextMediaItem(),
      hasPrevious = ctrl.hasPreviousMediaItem(),
      queueSize = ctrl.mediaItemCount,
      error = null,
    )
    syncPositionUpdates(ctrl.isPlaying)
  }

  fun release() {
    positionJob?.cancel()
    controller?.release()
    controller = null
  }
}
