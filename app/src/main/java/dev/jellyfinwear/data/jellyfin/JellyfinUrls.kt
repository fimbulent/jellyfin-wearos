package dev.jellyfinwear.data.jellyfin

import dev.jellyfinwear.data.settings.AudioFormat
import java.net.URLEncoder

/** Everything needed to address a server as a specific user/device. */
data class UrlConfig(
  val baseUrl: String,
  val token: String,
  val userId: String,
  val deviceId: String,
)

/**
 * Builds media and image URLs by hand.
 *
 * Deliberately not using the SDK's helpers: forcing a transcode requires precise control
 * of the negotiation parameters, and the rules below were established by measuring a real
 * server rather than reading docs.
 *
 * Auth rides in the `ApiKey` query parameter because these URLs are handed to ExoPlayer,
 * Coil and the download stack, which fetch them without our HTTP client and so cannot
 * attach the `Authorization` header. It must be `ApiKey`, not the legacy `api_key`
 * spelling: 10.11 servers can be configured to reject the legacy auth mechanisms
 * (`EnableLegacyAuthorization=false`) and their removal is scheduled. `ApiKey` is
 * accepted from 10.8 onwards, so this costs no compatibility.
 *
 * Pure Kotlin with no Android imports so it stays JVM-testable.
 */
object JellyfinUrls {

  /**
   * `/Audio/{id}/universal` decides direct-play vs transcode from the containers the
   * client claims to support. Listing only the target container is what forces a
   * transcode; listing the source container makes the server hand back the original file.
   */
  private fun universal(config: UrlConfig, trackId: String, params: Map<String, String>): String {
    val query = buildMap {
      put("userId", config.userId)
      put("deviceId", config.deviceId)
      putAll(params)
      put("ApiKey", config.token)
    }
    return "${config.baseUrl}/Audio/$trackId/universal?" + query.toQueryString()
  }

  /**
   * URL to stream a track.
   *
   * Transcoded playback goes over HLS. A progressive transcode answers every `Range`
   * request with a full `200` from byte 0, so ExoPlayer cannot seek within one; the HLS
   * playlist is `EXT-X-PLAYLIST-TYPE:VOD` with the full segment list up front, so seeking
   * works with no special handling.
   *
   * Original-quality playback uses the static endpoint, which does serve `Content-Length`
   * and honours `Range`.
   *
   * `segmentContainer=mp4` is load-bearing, not a preference. Jellyfin's default HLS
   * segment container is MPEG-TS, and it will happily mux Opus into it — but no MPEG-TS
   * spec assigns Opus a stream type, so ExoPlayer's `TsExtractor` finds no playable track.
   * The failure is silent and extremely confusing: the player reports STATE_READY, the
   * position advances off the standalone clock, the whole track shows as buffered, and no
   * decoder is ever created, so it looks like it is playing perfectly with the volume off.
   * Requesting fMP4 segments gives every codec a container ExoPlayer can demux.
   */
  fun streamUrl(config: UrlConfig, trackId: String, format: AudioFormat, bitrate: Int): String =
    if (!format.isTranscoded) {
      staticUrl(config, trackId)
    } else {
      val query = mapOf(
        "userId" to config.userId,
        "deviceId" to config.deviceId,
        "audioCodec" to format.codec,
        "segmentContainer" to "mp4",
        "maxStreamingBitrate" to bitrate.toString(),
        "ApiKey" to config.token,
      )
      "${config.baseUrl}/Audio/$trackId/main.m3u8?" + query.toQueryString()
    }

  /**
   * Containers the watch can play back from a file on disk, so keeping the original costs
   * nothing. Anything outside this set has to be transcoded even if it is small.
   */
  private val PLAYABLE_CONTAINERS = setOf(
    "mp3", "m4a", "m4b", "mp4", "aac", "ogg", "oga", "opus", "flac", "wav", "webm", "mka",
  )

  /**
   * How far above the target bitrate a source may sit and still be kept as-is.
   *
   * A file tagged "128 kbps" routinely measures a little over it — ID3 tags and container
   * overhead count towards the figure the server reports, and VBR overshoots — so an exact
   * comparison would re-encode almost every nominally-at-target file for a fraction of a
   * percent. Proportional rather than a fixed margin so it stays sensible at 96k and 256k
   * alike.
   */
  private const val BITRATE_TOLERANCE = 1.10

  /**
   * Whether a download should keep the server's original file instead of transcoding.
   *
   * Re-encoding something already at or below the target is pure loss: it is lossy →
   * lossy, it costs the server a transcode, and when the source is *well* below target it
   * makes the file bigger — a 32 kbps talk re-encoded to Opus 128k is roughly four times
   * the size of the original, for worse audio.
   *
   * [sourceBitrate] is derived from file size, so it includes container and tag overhead
   * and reads slightly high; [BITRATE_TOLERANCE] absorbs that.
   */
  fun downloadsOriginal(
    format: AudioFormat,
    targetBitrate: Int,
    sourceContainer: String?,
    sourceBitrate: Int?,
  ): Boolean {
    if (!format.isTranscoded) return true
    val container = sourceContainer?.lowercase() ?: return false
    if (container !in PLAYABLE_CONTAINERS) return false
    if (sourceBitrate == null || sourceBitrate <= 0) return false
    return sourceBitrate <= targetBitrate * BITRATE_TOLERANCE
  }

  /** Bitrate of the source file in bits per second, or null if it cannot be worked out. */
  fun sourceBitrate(sizeBytes: Long?, durationTicks: Long?): Int? {
    if (sizeBytes == null || sizeBytes <= 0) return null
    if (durationTicks == null || durationTicks <= 0) return null
    val seconds = durationTicks / 10_000_000.0
    return (sizeBytes * 8 / seconds).toInt()
  }

  /**
   * URL to download a track as a single file.
   *
   * Progressive rather than HLS: one request produces one playable file instead of ~70
   * segments, and the finished file seeks fine locally. Transcoded responses carry no
   * `Content-Length` and ignore `Range`, so callers must treat this as a one-shot stream
   * and restart from scratch on failure — see [estimatedBytes].
   *
   * When [downloadsOriginal] applies this returns the static endpoint instead, which is
   * both resumable and exact.
   */
  fun downloadUrl(
    config: UrlConfig,
    trackId: String,
    format: AudioFormat,
    bitrate: Int,
    sourceContainer: String? = null,
    sourceBitrate: Int? = null,
  ): String =
    if (downloadsOriginal(format, bitrate, sourceContainer, sourceBitrate)) {
      staticUrl(config, trackId)
    } else {
      universal(
        config, trackId,
        mapOf(
          // Claiming only the target container is what forces the transcode.
          "container" to format.container,
          "audioCodec" to format.codec,
          "transcodingContainer" to format.container,
          "transcodingProtocol" to "http",
          "maxStreamingBitrate" to bitrate.toString(),
          "audioBitRate" to bitrate.toString(),
          "maxAudioChannels" to "2",
        ),
      )
    }

  /** The original file, byte for byte. Supports `Content-Length` and `Range`. */
  fun staticUrl(config: UrlConfig, trackId: String): String =
    "${config.baseUrl}/Audio/$trackId/stream?" + mapOf(
      "static" to "true",
      "ApiKey" to config.token,
    ).toQueryString()

  /**
   * Album/artist art. [tag] busts the cache when the server's image changes; passing it
   * is what makes a long-lived Coil disk cache safe.
   */
  fun imageUrl(config: UrlConfig, itemId: String, tag: String?, maxWidth: Int): String? {
    if (tag == null) return null
    return "${config.baseUrl}/Items/$itemId/Images/Primary?" + mapOf(
      "maxWidth" to maxWidth.toString(),
      "tag" to tag,
      "quality" to "90",
    ).toQueryString()
  }

  /**
   * Expected size of a transcoded download, used for progress because the server sends no
   * `Content-Length`. Measured accurate to ~3% (predicted 7.09 MB vs actual 7.29 MB on a
   * 295 s track at 192 kbps), which is close enough for a progress ring.
   *
   * Returns null when the duration is unknown, in which case callers show indeterminate
   * progress rather than a wrong number.
   */
  fun estimatedBytes(durationTicks: Long?, bitrate: Int): Long? {
    if (durationTicks == null || durationTicks <= 0) return null
    val seconds = durationTicks / 10_000_000.0
    return (seconds * bitrate / 8).toLong()
  }

  private fun Map<String, String>.toQueryString(): String =
    entries.joinToString("&") { (k, v) ->
      "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
    }
}
