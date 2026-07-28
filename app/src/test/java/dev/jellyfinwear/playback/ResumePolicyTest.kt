package dev.jellyfinwear.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val MINUTE = 60 * 1000L

class ResumePolicyTest {

  @Test
  fun `an hour-long talk resumes where it was left`() {
    // The case this exists for: losing your place in a 90-minute talk means hunting for
    // it again on a 1.5" screen with no keyboard.
    assertEquals(42 * MINUTE, ResumePolicy.startPositionMs(90 * MINUTE, 42 * MINUTE))
  }

  @Test
  fun `a song restarts instead of resuming`() {
    // Starting a three-minute track 90 seconds in feels broken, and replaying it from the
    // top costs nothing.
    assertNull(ResumePolicy.startPositionMs(3 * MINUTE, 90 * 1000L))
  }

  @Test
  fun `a position near the start is ignored`() {
    assertNull(ResumePolicy.startPositionMs(90 * MINUTE, 20 * 1000L))
  }

  @Test
  fun `a position near the end is ignored`() {
    // Otherwise replaying a finished talk drops you at the closing seconds, which reads
    // as a broken track rather than as a resume.
    assertNull(ResumePolicy.startPositionMs(90 * MINUTE, 90 * MINUTE - 5_000L))
    assertNull(ResumePolicy.startPositionMs(90 * MINUTE, 90 * MINUTE))
  }

  @Test
  fun `no saved position means start from the beginning`() {
    assertNull(ResumePolicy.startPositionMs(90 * MINUTE, null))
  }

  @Test
  fun `an unknown duration does not resume`() {
    // Duration 0 means we could not check the near-the-end guard, so resuming would be a
    // guess.
    assertNull(ResumePolicy.startPositionMs(0, 42 * MINUTE))
  }

  @Test
  fun `the length threshold is applied at its boundary`() {
    val justUnder = ResumePolicy.MIN_RESUMABLE_MS - 1
    assertNull(ResumePolicy.startPositionMs(justUnder, 5 * MINUTE))
    assertEquals(
      5 * MINUTE,
      ResumePolicy.startPositionMs(ResumePolicy.MIN_RESUMABLE_MS, 5 * MINUTE),
    )
  }
}
