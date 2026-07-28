package dev.jellyfinwear.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.util.UnstableApi
import dev.jellyfinwear.AppContainer
import dev.jellyfinwear.JellyfinWearApp
import dev.jellyfinwear.data.settings.ServerSession
import dev.jellyfinwear.playback.PlaybackConnection
import dev.jellyfinwear.playback.PlaybackState
import dev.jellyfinwear.ui.browse.BrowseViewModel
import dev.jellyfinwear.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface Startup {
  data object Loading : Startup
  data object NeedsSetup : Startup
  data class Ready(val session: ServerSession) : Startup
}

@UnstableApi
class AppViewModel(private val container: AppContainer) : ViewModel() {

  /**
   * Resolves what to show on launch. Rebuilding the API client is a side effect of a
   * session appearing, so sign-in and cold start converge on the same path.
   */
  val startup: StateFlow<Startup> = container.settings.session
    .map { session ->
      if (session == null) {
        Startup.NeedsSetup
      } else {
        container.jellyfin.restore(session)
        Startup.Ready(session)
      }
    }
    .stateIn(viewModelScope, SharingStarted.Eagerly, Startup.Loading)

  val playback: PlaybackConnection get() = container.playback
  val playbackState: StateFlow<PlaybackState> get() = container.playback.state

  fun connectPlayback() = container.playback.connect()

  init {
    // start() uses ExistingWorkPolicy.KEEP, so anything left QUEUED by a killed worker has
    // no scheduled run. Kicking it here is the recovery path.
    viewModelScope.launch { runCatching { container.downloads.start() } }
  }

  fun signOut() {
    viewModelScope.launch {
      container.jellyfin.signOut()
      container.settings.clearSession()
    }
  }
}

/** Pulls [AppContainer] off the Application so ViewModels can be built without a DI framework. */
val CreationExtras.appContainer: AppContainer
  get() = (this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as JellyfinWearApp).container

@get:UnstableApi
val AppViewModelFactory = viewModelFactory {
  initializer { AppViewModel(appContainer) }
}

val SetupViewModelFactory = viewModelFactory {
  initializer { appContainer.let { dev.jellyfinwear.ui.setup.SetupViewModel(it.jellyfin, it.settings) } }
}

val BrowseViewModelFactory = viewModelFactory {
  initializer { BrowseViewModel(appContainer.library) }
}

val DownloadQueueViewModelFactory = viewModelFactory {
  initializer { dev.jellyfinwear.ui.downloads.DownloadQueueViewModel(appContainer.downloads) }
}

val SettingsViewModelFactory = viewModelFactory {
  initializer {
    appContainer.let { SettingsViewModel(it.settings, it.library, it.downloads, it.storage) }
  }
}
