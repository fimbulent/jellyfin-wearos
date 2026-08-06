package dev.jellyfinwear.data.jellyfin

import dev.jellyfinwear.data.settings.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * These encode behaviour measured against a real Jellyfin 10.10.7 server. The comments
 * record *why* each rule exists, because every one of them is a trap that produced a
 * wrong-looking-but-plausible result during development.
 */
class JellyfinUrlsTest {

  private val config = UrlConfig(
    baseUrl = "https://jf.example.net",
    token = "tok3n",
    userId = "user-1",
    deviceId = "device-1",
  )

  private val trackId = "track-1"

  // ---- Streaming ---------------------------------------------------------------------

  @Test
  fun `transcoded streaming uses HLS so seeking works`() {
    // A progressive transcode answers every Range request with a full 200 from byte 0,
    // so ExoPlayer cannot seek inside one. The HLS playlist is VOD with the whole
    // segment list up front, which makes seeking work with no special handling.
    val url = JellyfinUrls.streamUrl(config, trackId, AudioFormat.OPUS, 128_000)
    assertTrue(url, url.startsWith("https://jf.example.net/Audio/track-1/main.m3u8?"))
    assertTrue(url, url.contains("audioCodec=opus"))
    assertTrue(url, url.contains("maxStreamingBitrate=128000"))
  }

  @Test
  fun `transcoded streaming asks for fMP4 segments, never MPEG-TS`() {
    // Jellyfin defaults HLS to MPEG-TS and will mux Opus into it, but MPEG-TS has no
    // stream type for Opus, so ExoPlayer's TsExtractor exposes no track at all. That
    // fails silently — READY, clock advancing, no decoder — rather than erroring, so it
    // is worth pinning for every transcoded format, not just the Opus default.
    for (format in AudioFormat.entries.filter { it.isTranscoded }) {
      val url = JellyfinUrls.streamUrl(config, trackId, format, 128_000)
      assertTrue("$format: $url", url.contains("segmentContainer=mp4"))
    }
  }

  @Test
  fun `original streaming uses the static endpoint`() {
    // static=true is the only response that carries Content-Length and honours Range.
    val url = JellyfinUrls.streamUrl(config, trackId, AudioFormat.ORIGINAL, 128_000)
    assertTrue(url, url.startsWith("https://jf.example.net/Audio/track-1/stream?"))
    assertTrue(url, url.contains("static=true"))
    assertTrue(url, !url.contains("m3u8"))
  }

  // ---- Downloading -------------------------------------------------------------------

  @Test
  fun `transcoded download claims only the target container to force a transcode`() {
    // The server picks direct-play vs transcode from the containers the client claims to
    // support. Listing the source container gets the original FLAC back instead.
    val url = JellyfinUrls.downloadUrl(config, trackId, AudioFormat.OPUS, 128_000)
    assertTrue(url, url.contains("/Audio/track-1/universal?"))
    assertTrue(url, url.contains("container=ogg"))
    assertTrue(url, url.contains("audioCodec=opus"))
    assertTrue(url, url.contains("transcodingContainer=ogg"))
    assertTrue(url, url.contains("transcodingProtocol=http"))
  }

  @Test
  fun `download is progressive rather than HLS`() {
    // One request producing one file, instead of ~70 segments to stitch together.
    val url = JellyfinUrls.downloadUrl(config, trackId, AudioFormat.OPUS, 128_000)
    assertTrue(url, !url.contains("m3u8"))
  }

  @Test
  fun `original download keeps the resumable static endpoint`() {
    val url = JellyfinUrls.downloadUrl(config, trackId, AudioFormat.ORIGINAL, 128_000)
    assertTrue(url, url.contains("static=true"))
  }

  // ---- Keeping the original when transcoding would gain nothing ------------------------

  @Test
  fun `a source already at the target bitrate is kept as-is`() {
    // Re-encoding 128k mp3 to 128k opus is lossy to lossy for no size win, and costs the
    // server a transcode. Measured on a real talks library: 127,601 bps mp3.
    assertTrue(JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "mp3", 127_601))
  }

  @Test
  fun `a source slightly over the target is still kept as-is`() {
    // A file tagged "128 kbps" measures a little above it once tags and container
    // overhead are counted. An exact comparison would re-encode nearly every
    // nominally-at-target file for a fraction of a percent. Real measurement: 128,144.
    assertTrue(JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "mp3", 128_144))
    assertTrue(JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "mp3", 133_000))
  }

  @Test
  fun `a source far below the target is kept rather than inflated`() {
    // The case that matters most: re-encoding a 32k talk to 128k opus makes the file
    // roughly four times bigger *and* sounds worse.
    assertTrue(JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "mp3", 32_053))
  }

  @Test
  fun `a source well above the target is still transcoded`() {
    assertTrue(!JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "mp3", 320_000))
    // The whole reason the app transcodes at all: FLAC would eat the watch's storage.
    assertTrue(!JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "flac", 818_000))
  }

  @Test
  fun `a container the watch cannot play is transcoded whatever its bitrate`() {
    assertTrue(!JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "wma", 96_000))
    assertTrue(!JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "ape", 96_000))
  }

  @Test
  fun `unknown source details fall back to transcoding`() {
    // Guessing wrong here would either waste space or produce an unplayable file.
    assertTrue(!JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, null, 96_000))
    assertTrue(!JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "mp3", null))
    assertTrue(!JellyfinUrls.downloadsOriginal(AudioFormat.OPUS, 128_000, "mp3", 0))
  }

  @Test
  fun `keeping the original uses the static endpoint, not a transcode`() {
    val url = JellyfinUrls.downloadUrl(config, trackId, AudioFormat.OPUS, 128_000, "mp3", 127_601)
    assertTrue(url, url.contains("static=true"))
    assertTrue(url, !url.contains("/universal"))
  }

  @Test
  fun `source bitrate is derived from size and duration`() {
    // 33,610,840 bytes over 35.1 minutes; the server reports 127,601 bps for this file.
    val bitrate = JellyfinUrls.sourceBitrate(33_610_840, 21_064_000_000)
    assertNotNull(bitrate)
    assertTrue("$bitrate", bitrate!! in 126_000..130_000)
    assertNull(JellyfinUrls.sourceBitrate(null, 21_064_000_000))
    assertNull(JellyfinUrls.sourceBitrate(33_610_840, null))
    assertNull(JellyfinUrls.sourceBitrate(33_610_840, 0))
  }

  @Test
  fun `each format maps to its own container and codec`() {
    val opus = JellyfinUrls.downloadUrl(config, trackId, AudioFormat.OPUS, 96_000)
    val aac = JellyfinUrls.downloadUrl(config, trackId, AudioFormat.AAC, 96_000)
    val mp3 = JellyfinUrls.downloadUrl(config, trackId, AudioFormat.MP3, 96_000)
    assertTrue(opus, opus.contains("container=ogg") && opus.contains("audioCodec=opus"))
    assertTrue(aac, aac.contains("container=aac") && aac.contains("audioCodec=aac"))
    assertTrue(mp3, mp3.contains("container=mp3") && mp3.contains("audioCodec=mp3"))
  }

  // ---- Credentials and encoding ------------------------------------------------------

  @Test
  fun `urls carry the access token and device id`() {
    // deviceId ties the transcode session to this install; without it the server cannot
    // clean up abandoned transcodes.
    val url = JellyfinUrls.downloadUrl(config, trackId, AudioFormat.OPUS, 128_000)
    assertTrue(url, url.contains("ApiKey=tok3n"))
    // Not the legacy spelling: a 10.11 server with legacy auth disabled rejects api_key,
    // and its removal is scheduled. ApiKey works from 10.8 onwards.
    assertTrue(url, !url.contains("api_key="))
    assertTrue(url, url.contains("deviceId=device-1"))
    assertTrue(url, url.contains("userId=user-1"))
  }

  @Test
  fun `query values are url encoded`() {
    val awkward = config.copy(token = "a b+c/d", deviceId = "id&x")
    val url = JellyfinUrls.downloadUrl(awkward, trackId, AudioFormat.OPUS, 128_000)
    assertTrue(url, url.contains("ApiKey=a+b%2Bc%2Fd"))
    assertTrue(url, url.contains("deviceId=id%26x"))
  }

  // ---- Images ------------------------------------------------------------------------

  @Test
  fun `image url includes the tag so caches invalidate correctly`() {
    val url = JellyfinUrls.imageUrl(config, "album-1", "tag-abc", maxWidth = 96)
    assertNotNull(url)
    assertTrue(url!!, url.startsWith("https://jf.example.net/Items/album-1/Images/Primary?"))
    assertTrue(url, url.contains("tag=tag-abc"))
    assertTrue(url, url.contains("maxWidth=96"))
  }

  @Test
  fun `image url is null without a tag`() {
    // No tag means the server has no primary image; requesting it would 404.
    assertNull(JellyfinUrls.imageUrl(config, "album-1", null, maxWidth = 96))
  }

  // ---- Size estimation ---------------------------------------------------------------

  @Test
  fun `size estimate matches the measured transcode`() {
    // Real measurement: a 295.5 s track at 192 kbps produced 7,293,796 bytes.
    // The estimate is what drives the progress ring, since a transcoded response has no
    // Content-Length at all.
    val ticks = 2_955_165_530L // 295.5 s in 100 ns ticks
    val estimate = JellyfinUrls.estimatedBytes(ticks, 192_000)!!
    val actual = 7_293_796L
    val ratio = estimate.toDouble() / actual
    assertTrue("estimate $estimate vs actual $actual (ratio $ratio)", ratio in 0.9..1.1)
  }

  @Test
  fun `size estimate scales with bitrate`() {
    val ticks = 2_955_165_530L
    val low = JellyfinUrls.estimatedBytes(ticks, 96_000)!!
    val high = JellyfinUrls.estimatedBytes(ticks, 192_000)!!
    assertEquals(2.0, high.toDouble() / low, 0.01)
  }

  @Test
  fun `size estimate is null when duration is unknown`() {
    // Callers show indeterminate progress rather than an invented number.
    assertNull(JellyfinUrls.estimatedBytes(null, 128_000))
    assertNull(JellyfinUrls.estimatedBytes(0, 128_000))
  }
}
