package dev.jellyfinwear.ui

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Crown rotation, delivered from the Activity rather than through Compose focus.
 *
 * `Modifier.onRotaryScrollEvent` only fires for the *focused* composable, and on a screen
 * with nothing scrollable there is nothing that reliably holds focus: Wear navigation
 * arbitrates focus hierarchically, and neither a bare `FocusRequester` nor
 * `rememberActiveFocusRequester` inside a `HierarchicalFocusCoordinator` won it here —
 * verified on device, where not even `onFocusChanged` fired. Taking the event in
 * `Activity.onGenericMotionEvent` sidesteps focus entirely.
 *
 * This still cooperates with scrolling screens: a Compose scrollable that has focus
 * consumes the event first, so the Activity never sees it and lists keep scrolling
 * normally. [dispatch] reports whether anyone was listening so the Activity can fall back
 * to default handling.
 *
 * Deliberately a singleton: there is one Activity and one crown.
 */
object RotaryEvents {

  /**
   * Rotation in crown detents — one notch of the bezel is roughly 1.0, and positive means
   * the same direction that scrolls a list downwards.
   *
   * Detents rather than pixels on purpose. Pixels depend on
   * `ViewConfiguration.scaledVerticalScrollFactor`, which is ~100 on this watch, so a
   * pixel-based sensitivity constant is really a per-device constant in disguise — the
   * first attempt at this sent a single notch flying to the end of the track. A detent is
   * a physical quantity the user can feel.
   */
  private val _detents = MutableSharedFlow<Float>(extraBufferCapacity = 64)
  val detents: SharedFlow<Float> = _detents.asSharedFlow()

  /** Returns true when a screen is listening and the event should be treated as handled. */
  fun dispatch(detents: Float): Boolean {
    if (_detents.subscriptionCount.value == 0) return false
    return _detents.tryEmit(detents)
  }
}
