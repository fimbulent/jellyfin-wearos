package dev.jellyfinwear.ui.browse

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import dev.jellyfinwear.R
import dev.jellyfinwear.data.db.AlbumEntity
import dev.jellyfinwear.data.db.ArtistEntity
import dev.jellyfinwear.data.db.DownloadState
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.ui.components.ListScreen
import dev.jellyfinwear.ui.components.MediaRow
import kotlinx.coroutines.flow.Flow

/**
 * Browse screens are parameterised by [downloadsOnly] rather than duplicated. The
 * "Downloads" section is the same artist → album → track hierarchy reading a filtered
 * query, which is what keeps the two views from drifting apart.
 */

@Composable
fun ArtistsScreen(
  viewModel: BrowseViewModel,
  downloadsOnly: Boolean,
  onArtist: (ArtistEntity) -> Unit,
) {
  val artists by rememberFlow(downloadsOnly) { viewModel.artists(downloadsOnly) }
  LaunchedEffect(downloadsOnly) { viewModel.refreshArtists(downloadsOnly) }

  ListScreen(
    header = if (downloadsOnly) "Downloaded" else "Album artists",
    items = artists,
    emptyMessage = if (downloadsOnly) "Nothing downloaded yet" else "No artists found",
    loading = viewModel.isLoading("artists"),
    key = { it.id },
  ) { artist ->
    MediaRow(
      title = artist.name,
      artworkUrl = viewModel.artwork(artist.id, artist.imageTag),
      onClick = { onArtist(artist) },
    )
  }
}

@Composable
fun AlbumsScreen(
  viewModel: BrowseViewModel,
  artistId: String,
  artistName: String,
  downloadsOnly: Boolean,
  onAlbum: (AlbumEntity) -> Unit,
  actions: @Composable () -> Unit,
) {
  val albums by rememberFlow(artistId, downloadsOnly) { viewModel.albums(artistId, downloadsOnly) }
  LaunchedEffect(artistId, downloadsOnly) { viewModel.refreshAlbums(artistId, downloadsOnly) }

  ListScreen(
    header = artistName,
    items = albums,
    emptyMessage = if (downloadsOnly) "No downloaded albums" else "No albums",
    loading = viewModel.isLoading("albums:$artistId"),
    key = { it.id },
    leading = actions,
  ) { album ->
    MediaRow(
      title = album.name,
      subtitle = album.year?.toString(),
      artworkUrl = viewModel.artwork(album.id, album.imageTag),
      onClick = { onAlbum(album) },
    )
  }
}

@Composable
fun AllAlbumsScreen(
  viewModel: BrowseViewModel,
  downloadsOnly: Boolean,
  onAlbum: (AlbumEntity) -> Unit,
) {
  val albums by rememberFlow(downloadsOnly) { viewModel.allAlbums(downloadsOnly) }
  LaunchedEffect(downloadsOnly) { viewModel.refreshAllAlbums(downloadsOnly) }

  ListScreen(
    header = "Albums",
    items = albums,
    emptyMessage = if (downloadsOnly) "No downloaded albums" else "No albums",
    loading = viewModel.isLoading("allAlbums"),
    key = { it.id },
  ) { album ->
    MediaRow(
      title = album.name,
      subtitle = album.albumArtistName.ifBlank { null },
      artworkUrl = viewModel.artwork(album.id, album.imageTag),
      onClick = { onAlbum(album) },
    )
  }
}

/**
 * Track list for one album. The header doubles as the play-all affordance, and each row
 * shows its download state so the same screen serves online and offline browsing.
 */
@Composable
fun AlbumScreen(
  viewModel: BrowseViewModel,
  albumId: String,
  albumName: String,
  downloadsOnly: Boolean,
  onPlay: (tracks: List<TrackEntity>, index: Int) -> Unit,
  onDownloadTrack: (TrackEntity) -> Unit,
  onDeleteTrack: (TrackEntity) -> Unit,
  actions: @Composable (tracks: List<TrackEntity>) -> Unit,
) {
  val tracks by rememberFlow(albumId, downloadsOnly) { viewModel.tracks(albumId, downloadsOnly) }
  LaunchedEffect(albumId, downloadsOnly) { viewModel.refreshTracks(albumId, downloadsOnly) }

  val state = rememberTransformingLazyColumnState()
  ScreenScaffold(scrollState = state) { contentPadding: PaddingValues ->
    TransformingLazyColumn(
      state = state,
      contentPadding = contentPadding,
      modifier = Modifier.fillMaxSize(),
    ) {
      item { ListHeader { Text(albumName, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
      item { actions(tracks) }
      items(count = tracks.size, key = { tracks[it].id }) { index ->
        val track = tracks[index]
        MediaRow(
          title = track.name,
          subtitle = trackSubtitle(track),
          showArtwork = false,
          onClick = { onPlay(tracks, index) },
          trailing = {
            TrackDownloadButton(
              state = track.downloadState,
              onDownload = { onDownloadTrack(track) },
              onDelete = { onDeleteTrack(track) },
            )
          },
        )
      }
    }
  }
}

/**
 * Per-track download control. Downloading a single track is one of the stated
 * requirements, and a trailing icon keeps it discoverable without stealing the row tap,
 * which plays.
 */
@Composable
private fun TrackDownloadButton(
  state: DownloadState,
  onDownload: () -> Unit,
  onDelete: () -> Unit,
) {
  when (state) {
    DownloadState.COMPLETE -> IconButton(onClick = onDelete) {
      Icon(painterResource(R.drawable.ic_check), contentDescription = "Remove download")
    }
    DownloadState.QUEUED, DownloadState.RUNNING -> CircularProgressIndicator(
      modifier = Modifier.size(20.dp),
    )
    DownloadState.NONE, DownloadState.FAILED -> IconButton(onClick = onDownload) {
      Icon(painterResource(R.drawable.ic_download), contentDescription = "Download")
    }
  }
}

private fun trackSubtitle(track: TrackEntity): String? {
  val duration = track.durationMs.takeIf { it > 0 }?.let { formatDuration(it) }
  val marker = when (track.downloadState) {
    DownloadState.COMPLETE -> "Downloaded"
    DownloadState.QUEUED -> "Queued"
    DownloadState.RUNNING -> "Downloading"
    DownloadState.FAILED -> "Failed"
    DownloadState.NONE -> null
  }
  return listOfNotNull(duration, marker).joinToString(" · ").ifBlank { null }
}

fun formatDuration(millis: Long): String {
  val totalSeconds = millis / 1000
  val minutes = totalSeconds / 60
  val seconds = totalSeconds % 60
  return "%d:%02d".format(minutes, seconds)
}

/**
 * Collects a Room flow with an empty initial value so screens render before the first row.
 *
 * The flow is remembered against [keys] rather than collected directly. The repository
 * builds a *new* Flow object on every call, and `collectAsState` keys its producer on the
 * flow instance — so collecting inline would tear down and re-subscribe (and therefore
 * re-run the query) on every single recomposition.
 */
@Composable
private fun <T> rememberFlow(
  vararg keys: Any?,
  factory: () -> Flow<List<T>>,
): State<List<T>> = remember(*keys) { factory() }.collectAsState(initial = emptyList())
