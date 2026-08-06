package dev.jellyfinwear.data.jellyfin

import android.content.Context
import dev.jellyfinwear.BuildConfig
import dev.jellyfinwear.data.settings.ServerSession
import dev.jellyfinwear.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
// The extension overload takes (username, password); without this import the call
// resolves to UserApi's member overload, which wants an AuthenticateUserByName DTO.
import org.jellyfin.sdk.api.client.extensions.authenticateUserByName
import org.jellyfin.sdk.api.client.extensions.systemApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.createJellyfin
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo

/** Why a connection attempt failed, in terms we can show on a 1-inch screen. */
sealed class ConnectError(val message: String) {
  object Unreachable : ConnectError("Can't reach server")
  object NotJellyfin : ConnectError("Not a Jellyfin server")
  object BadCredentials : ConnectError("Wrong username or password")
  object StartingUp : ConnectError("Server is starting, try again")
  class Other(message: String) : ConnectError(message)
}

data class ServerProbe(val baseUrl: String, val serverName: String, val version: String)

/**
 * Owns the Jellyfin [ApiClient]. Authentication and browsing go through the SDK; stream
 * and download URLs are built by hand in [StreamUrls] because the quality settings need
 * precise control over the negotiation parameters.
 */
class JellyfinClient(
  private val appContext: Context,
  private val settings: SettingsRepository,
) {

  private val jellyfin = createJellyfin {
    clientInfo = ClientInfo(name = "Jellyfin Wear", version = BuildConfig.VERSION_NAME)
    context = appContext
  }

  @Volatile
  private var current: ApiClient? = null

  /** Throws if called before a session is established; callers are past the setup gate. */
  val api: ApiClient get() = requireNotNull(current) { "No authenticated Jellyfin session" }

  val apiOrNull: ApiClient? get() = current

  private suspend fun deviceInfo() = DeviceInfo(id = settings.deviceId(), name = android.os.Build.MODEL)

  private suspend fun clientFor(baseUrl: String, token: String? = null): ApiClient =
    jellyfin.createApi(baseUrl = baseUrl, accessToken = token, deviceInfo = deviceInfo())

  /**
   * Expands what the user typed into candidates to try in order. Typing a scheme on a
   * watch keyboard is painful, so "homeserver.example.net" is accepted and https is
   * preferred; 8096 is Jellyfin's default plain-HTTP port.
   */
  fun candidateUrls(input: String): List<String> {
    val trimmed = input.trim().removeSuffix("/")
    if (trimmed.isEmpty()) return emptyList()
    return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
      listOf(trimmed)
    } else {
      listOf("https://$trimmed", "http://$trimmed", "http://$trimmed:8096")
    }
  }

  /** Finds a reachable Jellyfin at [input] using the unauthenticated public-info endpoint. */
  suspend fun probe(input: String): Result<ServerProbe> = withContext(Dispatchers.IO) {
    val candidates = candidateUrls(input)
    if (candidates.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Enter a server address"))
    var lastError: ConnectError = ConnectError.Unreachable
    for (url in candidates) {
      try {
        val info = clientFor(url).systemApi.getPublicSystemInfo().content
        // A non-Jellyfin host can still answer 200; require the fields we depend on.
        val version = info.version
        if (info.id == null || version == null) {
          lastError = ConnectError.NotJellyfin
          continue
        }
        return@withContext Result.success(ServerProbe(url, info.serverName.orEmpty(), version))
      } catch (e: Exception) {
        lastError = when {
          // 10.11+ answers 503 while starting, restarting or shutting down. That is a
          // Jellyfin server, just not ready yet — "Not a Jellyfin server" would send the
          // user off to re-check an address that is actually right.
          (e as? InvalidStatusException)?.status == 503 -> ConnectError.StartingUp
          e is InvalidStatusException -> ConnectError.NotJellyfin
          else -> ConnectError.Unreachable
        }
      }
    }
    Result.failure(ConnectException(lastError))
  }

  /** Authenticates and installs the resulting client. Does not persist anything. */
  suspend fun login(baseUrl: String, username: String, password: String): Result<ServerSession> =
    withContext(Dispatchers.IO) {
      try {
        val client = clientFor(baseUrl)
        val result = client.userApi.authenticateUserByName(username = username, password = password).content
        val token = result.accessToken
        val user = result.user
        if (token == null || user == null) {
          return@withContext Result.failure(ConnectException(ConnectError.BadCredentials))
        }
        client.update(accessToken = token)
        current = client
        Result.success(ServerSession(baseUrl, token, user.id.toString(), user.name.orEmpty()))
      } catch (e: InvalidStatusException) {
        val error = when (e.status) {
          401 -> ConnectError.BadCredentials
          503 -> ConnectError.StartingUp
          else -> ConnectError.Other("Server error ${e.status}")
        }
        Result.failure(ConnectException(error))
      } catch (e: Exception) {
        Result.failure(ConnectException(ConnectError.Unreachable))
      }
    }

  /** Rebuilds the client from a stored session on cold start. */
  suspend fun restore(session: ServerSession) {
    current = clientFor(session.baseUrl, session.accessToken)
  }

  fun signOut() {
    current = null
  }
}

class ConnectException(val error: ConnectError) : Exception(error.message)
