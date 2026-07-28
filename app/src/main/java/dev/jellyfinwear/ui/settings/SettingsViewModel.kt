package dev.jellyfinwear.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.jellyfinwear.data.LibraryRepository
import dev.jellyfinwear.data.download.DownloadRepository
import dev.jellyfinwear.data.download.StorageInfo
import dev.jellyfinwear.data.download.StorageStats
import dev.jellyfinwear.data.settings.AudioFormat
import dev.jellyfinwear.data.settings.DownloadPolicy
import dev.jellyfinwear.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(
  private val settings: SettingsRepository,
  private val library: LibraryRepository,
  private val downloads: DownloadRepository,
  private val storageStats: StorageStats,
) : ViewModel() {

  val streamFormat = settings.streamFormat.stateIn(viewModelScope, SharingStarted.Eagerly, AudioFormat.OPUS)
  val streamBitrate = settings.streamBitrate.stateIn(viewModelScope, SharingStarted.Eagerly, 128_000)
  val downloadFormat = settings.downloadFormat.stateIn(viewModelScope, SharingStarted.Eagerly, AudioFormat.OPUS)
  val downloadBitrate = settings.downloadBitrate.stateIn(viewModelScope, SharingStarted.Eagerly, 128_000)
  val downloadPolicy = settings.downloadPolicy.stateIn(viewModelScope, SharingStarted.Eagerly, DownloadPolicy.CHARGING_AND_UNMETERED)
  val requireHeadphones = settings.requireHeadphones.stateIn(viewModelScope, SharingStarted.Eagerly, true)

  val downloadedCount: StateFlow<Int> = library.downloadedCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)

  var storage by mutableStateOf<StorageInfo?>(null)
    private set

  fun refreshStorage() {
    viewModelScope.launch {
      // Walks the downloads directory, so keep it off the main thread.
      storage = withContext(Dispatchers.IO) { storageStats.read() }
    }
  }

  fun setStreamFormat(value: AudioFormat) = viewModelScope.launch { settings.setStreamFormat(value) }
  fun setStreamBitrate(value: Int) = viewModelScope.launch { settings.setStreamBitrate(value) }
  fun setDownloadFormat(value: AudioFormat) = viewModelScope.launch { settings.setDownloadFormat(value) }
  fun setDownloadBitrate(value: Int) = viewModelScope.launch { settings.setDownloadBitrate(value) }
  fun setDownloadPolicy(value: DownloadPolicy) = viewModelScope.launch {
    settings.setDownloadPolicy(value)
    // Re-enqueue so a loosened constraint takes effect immediately instead of waiting for
    // the next time something is queued. reschedule() preserves the queue — cancelAll()
    // would silently throw away everything the user had lined up.
    downloads.reschedule()
  }

  fun setRequireHeadphones(value: Boolean) = viewModelScope.launch { settings.setRequireHeadphones(value) }

  fun deleteAllDownloads() {
    viewModelScope.launch {
      downloads.deleteAll()
      refreshStorage()
    }
  }
}
