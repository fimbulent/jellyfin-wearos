package dev.jellyfinwear.data.jellyfin

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.playStateApi
import org.jellyfin.sdk.model.api.PlaybackProgressInfo
import org.jellyfin.sdk.model.api.PlaybackStartInfo
import org.jellyfin.sdk.model.api.PlaybackStopInfo
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackOrder
import org.jellyfin.sdk.model.api.RepeatMode
import java.util.UUID

/**
 * Reports playback to the server so "recently played", play counts and resume positions
 * stay in sync with other clients.
 *
 * All calls are best-effort: telemetry must never take down playback, so failures are
 * swallowed. This matters more than usual here because the watch is frequently offline
 * while music continues from local files.
 */
class PlaybackReporter(private val client: JellyfinClient) {

  suspend fun started(trackId: String, positionMs: Long, transcoded: Boolean) = report {
    client.api.playStateApi.reportPlaybackStart(
      PlaybackStartInfo(
        itemId = UUID.fromString(trackId),
        positionTicks = positionMs.toTicks(),
        isPaused = false,
        isMuted = false,
        canSeek = true,
        playMethod = if (transcoded) PlayMethod.TRANSCODE else PlayMethod.DIRECT_PLAY,
        repeatMode = RepeatMode.REPEAT_NONE,
        playbackOrder = PlaybackOrder.DEFAULT,
      ),
    )
  }

  suspend fun progress(trackId: String, positionMs: Long, paused: Boolean, transcoded: Boolean) = report {
    client.api.playStateApi.reportPlaybackProgress(
      PlaybackProgressInfo(
        itemId = UUID.fromString(trackId),
        positionTicks = positionMs.toTicks(),
        isPaused = paused,
        isMuted = false,
        canSeek = true,
        playMethod = if (transcoded) PlayMethod.TRANSCODE else PlayMethod.DIRECT_PLAY,
        repeatMode = RepeatMode.REPEAT_NONE,
        playbackOrder = PlaybackOrder.DEFAULT,
      ),
    )
  }

  suspend fun stopped(trackId: String, positionMs: Long) = report {
    client.api.playStateApi.reportPlaybackStopped(
      PlaybackStopInfo(
        itemId = UUID.fromString(trackId),
        positionTicks = positionMs.toTicks(),
        failed = false,
      ),
    )
  }

  /**
   * Failures are swallowed but logged.
   *
   * Worth knowing: the server accepts these calls with **204 and records nothing** when
   * the session was authenticated with an API key rather than a user login, because there
   * is no user to attribute the position to. That is indistinguishable from success at
   * this layer, so if resume positions are not updating, check how the session was
   * created before suspecting this code.
   */
  private suspend fun report(block: suspend () -> Unit) {
    if (client.apiOrNull == null) return
    withContext(Dispatchers.IO) {
      runCatching { block() }
        .onFailure { Log.w("PlaybackReporter", "Playback report failed", it) }
    }
  }

  /** Jellyfin measures position in 100-nanosecond ticks. */
  private fun Long.toTicks(): Long = this * 10_000L
}
