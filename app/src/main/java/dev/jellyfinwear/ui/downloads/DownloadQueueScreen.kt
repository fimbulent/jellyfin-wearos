package dev.jellyfinwear.ui.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import dev.jellyfinwear.data.db.DownloadState
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.data.download.DownloadRepository
import dev.jellyfinwear.ui.components.ListScreen
import dev.jellyfinwear.ui.components.MediaRow
import kotlinx.coroutines.flow.Flow

class DownloadQueueViewModel(private val downloads: DownloadRepository) : ViewModel() {
  val pending: Flow<List<TrackEntity>> = downloads.pending()
  val progress = downloads.progress
  suspend fun cancelAll() = downloads.cancelAll()
  suspend fun retry(track: TrackEntity) = downloads.downloadTracks(listOf(track.id))
}

/**
 * Live view of the download queue.
 *
 * Without this, a queue of hundreds of tracks is only visible as a per-track label buried
 * inside one album screen, and a failure is effectively invisible.
 */
@Composable
fun DownloadQueueScreen(
  viewModel: DownloadQueueViewModel,
  onCancelAll: () -> Unit,
) {
  val pending by viewModel.pending.collectAsState(initial = emptyList())
  val progress by viewModel.progress.collectAsState()

  ListScreen(
    header = if (pending.isEmpty()) "Queue" else "Queue (${pending.size})",
    items = pending,
    emptyMessage = "Nothing queued",
    key = { it.id },
    leading = if (pending.isEmpty()) null else {
      { MediaRow(title = "Cancel all", showArtwork = false, onClick = onCancelAll) }
    },
  ) { track ->
    val percent = progress[track.id]
    MediaRow(
      title = track.name,
      subtitle = when {
        track.downloadState == DownloadState.RUNNING && percent != null -> "$percent%"
        // No Content-Length on a transcode, so if the duration was unknown there is no
        // honest percentage to show.
        track.downloadState == DownloadState.RUNNING -> "Downloading"
        else -> track.albumName.ifBlank { "Queued" }
      },
      showArtwork = false,
      onClick = {},
    )
  }
}

/** Failed downloads, shown separately so they are actionable rather than buried. */
@Composable
fun FailedDownloadsRow(failed: List<TrackEntity>, onRetry: () -> Unit) {
  if (failed.isEmpty()) return
  MediaRow(
    title = "${failed.size} failed",
    subtitle = failed.firstOrNull()?.downloadError,
    showArtwork = false,
    onClick = onRetry,
  )
}
