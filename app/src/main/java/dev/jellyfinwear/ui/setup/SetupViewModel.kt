package dev.jellyfinwear.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.jellyfinwear.data.jellyfin.ConnectException
import dev.jellyfinwear.data.jellyfin.JellyfinClient
import dev.jellyfinwear.data.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SetupState(
  val serverInput: String = "",
  val resolvedUrl: String? = null,
  val serverName: String = "",
  val username: String = "",
  val password: String = "",
  val busy: Boolean = false,
  val error: String? = null,
  val signedIn: Boolean = false,
)

class SetupViewModel(
  private val jellyfin: JellyfinClient,
  private val settings: SettingsRepository,
) : ViewModel() {

  private val _state = MutableStateFlow(SetupState())
  val state: StateFlow<SetupState> = _state.asStateFlow()

  fun setServerInput(value: String) = _state.update { it.copy(serverInput = value, error = null) }
  fun setUsername(value: String) = _state.update { it.copy(username = value, error = null) }
  fun setPassword(value: String) = _state.update { it.copy(password = value, error = null) }

  /** Probes the typed address; on success the caller advances to the login step. */
  fun connect(onConnected: () -> Unit) {
    val input = _state.value.serverInput
    if (input.isBlank()) {
      _state.update { it.copy(error = "Enter a server address") }
      return
    }
    _state.update { it.copy(busy = true, error = null) }
    viewModelScope.launch {
      jellyfin.probe(input)
        .onSuccess { probe ->
          _state.update {
            it.copy(busy = false, resolvedUrl = probe.baseUrl, serverName = probe.serverName)
          }
          onConnected()
        }
        .onFailure { e ->
          _state.update { it.copy(busy = false, error = e.readableMessage()) }
        }
    }
  }

  fun signIn() {
    val current = _state.value
    val url = current.resolvedUrl ?: return
    if (current.username.isBlank()) {
      _state.update { it.copy(error = "Enter a username") }
      return
    }
    _state.update { it.copy(busy = true, error = null) }
    viewModelScope.launch {
      jellyfin.login(url, current.username, current.password)
        .onSuccess { session ->
          settings.saveSession(session)
          // Drop the password from memory as soon as it has served its purpose.
          _state.update { it.copy(busy = false, password = "", signedIn = true) }
        }
        .onFailure { e ->
          _state.update { it.copy(busy = false, error = e.readableMessage()) }
        }
    }
  }

  private fun Throwable.readableMessage(): String =
    (this as? ConnectException)?.error?.message ?: message ?: "Something went wrong"
}
