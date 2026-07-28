package dev.jellyfinwear.ui.browse

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import dev.jellyfinwear.data.db.AlbumEntity
import dev.jellyfinwear.data.db.TrackEntity
import dev.jellyfinwear.ui.components.CenteredMessage
import dev.jellyfinwear.ui.components.CenteredProgress
import dev.jellyfinwear.ui.components.MediaRow
import dev.jellyfinwear.ui.components.rememberTextInput

@Composable
fun SearchScreen(
  viewModel: BrowseViewModel,
  onAlbum: (AlbumEntity) -> Unit,
  onPlayTrack: (List<TrackEntity>, Int) -> Unit,
) {
  var term by remember { mutableStateOf("") }
  val promptForTerm = rememberTextInput { entered ->
    term = entered
    viewModel.search(entered)
  }
  val results = viewModel.searchResults
  val loading = viewModel.isLoading("search")

  val state = rememberTransformingLazyColumnState()
  ScreenScaffold(scrollState = state) { contentPadding: PaddingValues ->
    TransformingLazyColumn(
      state = state,
      contentPadding = contentPadding,
      modifier = Modifier.fillMaxSize(),
    ) {
      item { ListHeader { Text("Search") } }
      item {
        MediaRow(
          title = term.ifBlank { "Tap to search" },
          showArtwork = false,
          onClick = { promptForTerm("Search") },
        )
      }
      when {
        loading -> item { CenteredProgress(Modifier.fillMaxSize()) }
        results == null -> Unit
        results.albums.isEmpty() && results.tracks.isEmpty() ->
          item { CenteredMessage("No matches for \"$term\"") }
        else -> {
          if (results.albums.isNotEmpty()) {
            item { ListHeader { Text("Albums") } }
            items(count = results.albums.size, key = { "album-" + results.albums[it].id }) { index ->
              val album = results.albums[index]
              MediaRow(
                title = album.name,
                subtitle = album.albumArtistName.ifBlank { null },
                artworkUrl = viewModel.artwork(album.id, album.imageTag),
                onClick = { onAlbum(album) },
              )
            }
          }
          if (results.tracks.isNotEmpty()) {
            item { ListHeader { Text("Tracks") } }
            items(count = results.tracks.size, key = { "track-" + results.tracks[it].id }) { index ->
              val track = results.tracks[index]
              MediaRow(
                title = track.name,
                subtitle = track.artistName.ifBlank { track.albumName }.ifBlank { null },
                artworkUrl = viewModel.artwork(track.albumId ?: track.id, track.imageTag),
                onClick = { onPlayTrack(results.tracks, index) },
              )
            }
          }
        }
      }
    }
  }
}
