package dev.jellyfinwear.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore("settings")

/** An authenticated connection to a Jellyfin server. */
data class ServerSession(
  val baseUrl: String,
  val accessToken: String,
  val userId: String,
  val userName: String,
) {
  init {
    require(isJellyfinUserId(userId)) {
      "userId must be a Jellyfin user id (a GUID), was '$userId'"
    }
  }
}

/**
 * Whether [value] is shaped like a Jellyfin user id.
 *
 * Jellyfin identifies users by GUID, and every user-scoped endpoint binds `userId` as one:
 * anything else — a username, say — is answered with 400 before the request is looked at.
 * The SDK's calls are typed and cannot get this wrong, but the hand-built stream and
 * download URLs in `JellyfinUrls` carry the stored string verbatim, so a malformed id
 * shows up as every transcode failing with "HTTP 400" while original-quality playback,
 * which sends no user id, keeps working. Accepts the dashed form the SDK produces and the
 * 32-hex-digit form Jellyfin's own URLs use.
 */
fun isJellyfinUserId(value: String): Boolean = USER_ID_PATTERN.matches(value)

private val USER_ID_PATTERN = Regex(
  "[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}",
)

/**
 * Transcode targets, measured against the real server. Ordering here is the order shown
 * in Settings.
 *
 * `OPUS` is the default: on a 4:55 FLAC it had the fastest time-to-first-byte (1.05 s vs
 * 16.51 s for m4a), the fastest total transcode, and a correct duration header. Raw ADTS
 * `AAC` streams promptly but carries no container header, so players infer duration from
 * bitrate and get it wrong by ~2.4%; it is offered but not default. m4a is deliberately
 * absent — Jellyfin muxes it without `frag_keyframe`, so nothing flushes until the whole
 * transcode finishes.
 */
enum class AudioFormat(val container: String, val codec: String, val label: String, val ext: String) {
  OPUS("ogg", "opus", "Opus", "ogg"),
  AAC("aac", "aac", "AAC", "aac"),
  MP3("mp3", "mp3", "MP3", "mp3"),
  ORIGINAL("", "", "Original", "");

  val isTranscoded: Boolean get() = this != ORIGINAL
}

/** Bitrates offered for transcoding, in bits per second. */
val BITRATE_CHOICES = listOf(96_000, 128_000, 160_000, 192_000, 256_000)

/** When the download queue is allowed to run. */
enum class DownloadPolicy(val label: String) {
  CHARGING_AND_UNMETERED("Charging + Wi-Fi"),
  UNMETERED("Wi-Fi only"),
  ANY("Anytime"),
}

class SettingsRepository(private val context: Context) {

  private object Keys {
    val SERVER_URL = stringPreferencesKey("server_url")
    val ACCESS_TOKEN = stringPreferencesKey("access_token")
    val USER_ID = stringPreferencesKey("user_id")
    val USER_NAME = stringPreferencesKey("user_name")
    val DEVICE_ID = stringPreferencesKey("device_id")
    val STREAM_FORMAT = stringPreferencesKey("stream_format")
    val STREAM_BITRATE = intPreferencesKey("stream_bitrate")
    val DOWNLOAD_FORMAT = stringPreferencesKey("download_format")
    val DOWNLOAD_BITRATE = intPreferencesKey("download_bitrate")
    val DOWNLOAD_POLICY = stringPreferencesKey("download_policy")
    val REQUIRE_HEADPHONES = booleanPreferencesKey("require_headphones")
  }

  private val data get() = context.settingsDataStore.data

  val session: Flow<ServerSession?> = data.map { prefs ->
    val url = prefs[Keys.SERVER_URL]
    val token = prefs[Keys.ACCESS_TOKEN]
    val userId = prefs[Keys.USER_ID]
    // A stored id that is not a GUID cannot have come from login (which writes the SDK's
    // UUID) — it is a session seeded by other means, and honouring it would sign the user
    // into an app where every transcode fails. Treating it as "no session" sends them to
    // sign in again, which overwrites it with a good one.
    if (url != null && token != null && userId != null && isJellyfinUserId(userId)) {
      ServerSession(url, token, userId, prefs[Keys.USER_NAME].orEmpty())
    } else {
      null
    }
  }

  val streamFormat: Flow<AudioFormat> = data.map { it.format(Keys.STREAM_FORMAT, AudioFormat.OPUS) }
  val streamBitrate: Flow<Int> = data.map { it[Keys.STREAM_BITRATE] ?: 128_000 }
  val downloadFormat: Flow<AudioFormat> = data.map { it.format(Keys.DOWNLOAD_FORMAT, AudioFormat.OPUS) }
  val downloadBitrate: Flow<Int> = data.map { it[Keys.DOWNLOAD_BITRATE] ?: 128_000 }
  val downloadPolicy: Flow<DownloadPolicy> = data.map { prefs ->
    prefs[Keys.DOWNLOAD_POLICY]?.let { runCatching { DownloadPolicy.valueOf(it) }.getOrNull() }
      ?: DownloadPolicy.CHARGING_AND_UNMETERED
  }

  /**
   * Whether playback refuses to start unless headphones are connected. On by default:
   * music through a watch speaker sounds bad and broadcasts what you are listening to, so
   * the speaker is opt-in rather than the fallback you get by accident.
   */
  val requireHeadphones: Flow<Boolean> = data.map { it[Keys.REQUIRE_HEADPHONES] ?: true }

  private fun Preferences.format(key: Preferences.Key<String>, fallback: AudioFormat) =
    this[key]?.let { runCatching { AudioFormat.valueOf(it) }.getOrNull() } ?: fallback

  /**
   * Stable per-install identifier. Jellyfin ties transcoding sessions to this, so it must
   * survive restarts — a fresh id on every launch orphans server-side transcodes.
   */
  suspend fun deviceId(): String {
    context.settingsDataStore.data.first()[Keys.DEVICE_ID]?.let { return it }
    val generated = UUID.randomUUID().toString()
    context.settingsDataStore.edit { it[Keys.DEVICE_ID] = generated }
    return generated
  }

  /** Persists the access token only — the password is never written to disk. */
  suspend fun saveSession(session: ServerSession) {
    context.settingsDataStore.edit {
      it[Keys.SERVER_URL] = session.baseUrl
      it[Keys.ACCESS_TOKEN] = session.accessToken
      it[Keys.USER_ID] = session.userId
      it[Keys.USER_NAME] = session.userName
    }
  }

  suspend fun clearSession() {
    context.settingsDataStore.edit {
      it.remove(Keys.SERVER_URL)
      it.remove(Keys.ACCESS_TOKEN)
      it.remove(Keys.USER_ID)
      it.remove(Keys.USER_NAME)
    }
  }

  suspend fun setStreamFormat(value: AudioFormat) = edit { it[Keys.STREAM_FORMAT] = value.name }
  suspend fun setStreamBitrate(value: Int) = edit { it[Keys.STREAM_BITRATE] = value }
  suspend fun setDownloadFormat(value: AudioFormat) = edit { it[Keys.DOWNLOAD_FORMAT] = value.name }
  suspend fun setDownloadBitrate(value: Int) = edit { it[Keys.DOWNLOAD_BITRATE] = value }
  suspend fun setDownloadPolicy(value: DownloadPolicy) = edit { it[Keys.DOWNLOAD_POLICY] = value.name }
  suspend fun setRequireHeadphones(value: Boolean) = edit { it[Keys.REQUIRE_HEADPHONES] = value }

  private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
    context.settingsDataStore.edit(block)
  }
}
