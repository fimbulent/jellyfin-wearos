package dev.jellyfinwear.playback

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Refuses to *start* playback while [blocked] returns true. Pause, seek and skip are left
 * alone; only going from stopped to playing is gated.
 *
 * This wraps the player rather than living in the UI because a Compose `onClick` is not
 * the only way to press play. The media notification, the watch-face media chip, Bluetooth
 * transport controls and playback resumption all talk straight to the MediaSession and
 * never go near the app's own screens. Since the session is built over this wrapper, every
 * one of those routes lands here instead of needing its own check.
 */
@UnstableApi
class HeadphoneGatePlayer(
  player: Player,
  private val blocked: () -> Boolean,
) : ForwardingSimpleBasePlayer(player) {

  override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
    if (playWhenReady && blocked()) {
      // Returning without delegating leaves the wrapped player paused. SimpleBasePlayer
      // then re-emits the unchanged state, so a controller that optimistically flipped its
      // button to "playing" snaps back instead of showing a lie.
      return Futures.immediateVoidFuture()
    }
    return super.handleSetPlayWhenReady(playWhenReady)
  }
}
