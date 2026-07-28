package dev.jellyfinwear.playback

/**
 * Decides whether playback should pick up where it left off.
 *
 * Deliberately conservative. Resuming is what you want for an hour-long talk, where
 * losing your place means hunting for it with no keyboard and a 1.5" screen. It is
 * usually *not* what you want for a song: restarting a three-minute track costs nothing,
 * whereas silently starting it 90 seconds in feels broken.
 *
 * So the rule is length-based rather than percentage-based — [MIN_RESUMABLE_MS] is what
 * separates "a talk" from "a track". Pure Kotlin with no Android imports so it stays
 * JVM-testable.
 */
object ResumePolicy {

  /** Only items at least this long resume; shorter ones restart. */
  const val MIN_RESUMABLE_MS = 10 * 60 * 1000L

  /** Ignore a saved position this close to the start — it is not worth the surprise. */
  const val MIN_POSITION_MS = 60 * 1000L

  /**
   * Ignore a saved position this close to the end.
   *
   * Without it, finishing a talk and playing it again would drop you at the closing
   * seconds, which looks like the track is broken.
   */
  const val MIN_REMAINING_MS = 60 * 1000L

  /**
   * Where playback should start, or `null` to start from the beginning.
   *
   * @param durationMs length of the item, or 0 if unknown
   * @param savedPositionMs position previously reported to the server
   */
  fun startPositionMs(durationMs: Long, savedPositionMs: Long?): Long? {
    val saved = savedPositionMs ?: return null
    if (durationMs < MIN_RESUMABLE_MS) return null
    if (saved < MIN_POSITION_MS) return null
    if (durationMs - saved < MIN_REMAINING_MS) return null
    return saved
  }
}
