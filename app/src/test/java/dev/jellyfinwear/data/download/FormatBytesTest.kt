package dev.jellyfinwear.data.download

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatBytesTest {

  @Test
  fun `formats across unit boundaries`() {
    assertEquals("512 B", formatBytes(512))
    assertEquals("1.0 kB", formatBytes(1_000))
    assertEquals("4.9 MB", formatBytes(4_928_297)) // one Opus 128k track, measured
    assertEquals("7.3 MB", formatBytes(7_293_796)) // one Opus 192k track, measured
    assertEquals("19.8 GB", formatBytes(19_800_000_000))
  }

  @Test
  fun `drops the decimal once it stops adding information`() {
    // "150 GB" reads better than "150.0 GB" on a watch, where width is scarce.
    assertEquals("150 GB", formatBytes(150_000_000_000))
    assertEquals("99.9 GB", formatBytes(99_900_000_000))
  }

  @Test
  fun `handles zero`() {
    assertEquals("0 B", formatBytes(0))
  }
}
