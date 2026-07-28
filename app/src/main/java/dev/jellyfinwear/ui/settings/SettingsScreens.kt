package dev.jellyfinwear.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import dev.jellyfinwear.data.download.formatBytes
import dev.jellyfinwear.data.settings.AudioFormat
import dev.jellyfinwear.data.settings.BITRATE_CHOICES
import dev.jellyfinwear.data.settings.DownloadPolicy
import dev.jellyfinwear.ui.components.MediaRow

@Composable
fun SettingsScreen(
  viewModel: SettingsViewModel,
  serverName: String,
  onStorage: () -> Unit,
  onQueue: () -> Unit,
  onSignOut: () -> Unit,
) {
  val streamFormat by viewModel.streamFormat.collectAsState()
  val streamBitrate by viewModel.streamBitrate.collectAsState()
  val downloadFormat by viewModel.downloadFormat.collectAsState()
  val downloadBitrate by viewModel.downloadBitrate.collectAsState()
  val policy by viewModel.downloadPolicy.collectAsState()
  val requireHeadphones by viewModel.requireHeadphones.collectAsState()

  val state = rememberTransformingLazyColumnState()
  ScreenScaffold(scrollState = state) { contentPadding: PaddingValues ->
    TransformingLazyColumn(
      state = state,
      contentPadding = contentPadding,
      modifier = Modifier.fillMaxSize(),
    ) {
      item { ListHeader { Text("Playback") } }
      item {
        MediaRow(
          title = "Require headphones",
          subtitle = if (requireHeadphones) "On · never the watch speaker" else "Off · watch speaker allowed",
          showArtwork = false,
          onClick = { viewModel.setRequireHeadphones(!requireHeadphones) },
        )
      }

      item { ListHeader { Text("Streaming") } }
      item {
        MediaRow(
          title = "Quality",
          subtitle = qualityLabel(streamFormat, streamBitrate),
          showArtwork = false,
          onClick = { viewModel.setStreamFormat(streamFormat.next()) },
        )
      }
      item {
        MediaRow(
          title = "Bitrate",
          subtitle = bitrateLabel(streamBitrate, streamFormat),
          showArtwork = false,
          onClick = { viewModel.setStreamBitrate(nextBitrate(streamBitrate)) },
        )
      }

      item { ListHeader { Text("Downloads") } }
      item {
        MediaRow(
          title = "Format",
          subtitle = qualityLabel(downloadFormat, downloadBitrate),
          showArtwork = false,
          onClick = { viewModel.setDownloadFormat(downloadFormat.next()) },
        )
      }
      item {
        MediaRow(
          title = "Bitrate",
          subtitle = bitrateLabel(downloadBitrate, downloadFormat),
          showArtwork = false,
          onClick = { viewModel.setDownloadBitrate(nextBitrate(downloadBitrate)) },
        )
      }
      item {
        MediaRow(
          title = "Download when",
          subtitle = policy.label,
          showArtwork = false,
          onClick = { viewModel.setDownloadPolicy(policy.next()) },
        )
      }
      item {
        MediaRow(title = "Storage", showArtwork = false, onClick = onStorage)
      }
      item {
        MediaRow(title = "Queue", showArtwork = false, onClick = onQueue)
      }

      item { ListHeader { Text("Server") } }
      item {
        MediaRow(
          title = "Sign out",
          subtitle = serverName.ifBlank { null },
          showArtwork = false,
          onClick = onSignOut,
        )
      }
    }
  }
}

@Composable
fun StorageScreen(viewModel: SettingsViewModel, onDeleteAll: () -> Unit) {
  LaunchedEffect(Unit) { viewModel.refreshStorage() }
  val storage = viewModel.storage
  val count by viewModel.downloadedCount.collectAsState()

  val state = rememberTransformingLazyColumnState()
  ScreenScaffold(scrollState = state) { contentPadding: PaddingValues ->
    TransformingLazyColumn(
      state = state,
      contentPadding = contentPadding,
      modifier = Modifier.fillMaxSize(),
    ) {
      item { ListHeader { Text("Storage") } }
      item {
        MediaRow(
          title = "Downloads",
          subtitle = storage?.let { "${formatBytes(it.downloadsBytes)} · $count tracks" } ?: "Measuring…",
          showArtwork = false,
          onClick = { viewModel.refreshStorage() },
        )
      }
      item {
        MediaRow(
          title = "Free space",
          subtitle = storage?.let { "${formatBytes(it.availableBytes)} of ${formatBytes(it.totalBytes)}" } ?: "…",
          showArtwork = false,
          onClick = { viewModel.refreshStorage() },
        )
      }
      item {
        MediaRow(
          title = "Delete all downloads",
          subtitle = storage?.let { formatBytes(it.downloadsBytes) },
          showArtwork = false,
          onClick = onDeleteAll,
        )
      }
    }
  }
}

private fun qualityLabel(format: AudioFormat, bitrate: Int): String =
  if (format.isTranscoded) "${format.label} ${bitrate / 1000}k" else format.label

private fun bitrateLabel(bitrate: Int, format: AudioFormat): String =
  if (format.isTranscoded) "${bitrate / 1000} kbps" else "Not used at original quality"

/** Settings rows cycle through their options on tap — a picker is overkill on a watch. */
private fun AudioFormat.next(): AudioFormat =
  AudioFormat.entries[(ordinal + 1) % AudioFormat.entries.size]

private fun DownloadPolicy.next(): DownloadPolicy =
  DownloadPolicy.entries[(ordinal + 1) % DownloadPolicy.entries.size]

private fun nextBitrate(current: Int): Int {
  val index = BITRATE_CHOICES.indexOf(current)
  return BITRATE_CHOICES[if (index == -1) 0 else (index + 1) % BITRATE_CHOICES.size]
}
