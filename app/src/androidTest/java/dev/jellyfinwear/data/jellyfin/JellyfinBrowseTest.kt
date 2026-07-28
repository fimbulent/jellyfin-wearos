package dev.jellyfinwear.data.jellyfin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.jellyfinwear.data.settings.ServerSession
import dev.jellyfinwear.data.settings.SettingsRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the browse endpoints against a real server. This is the test that actually
 * validates the query-parameter names, sort keys and DTO field mappings — none of which
 * the compiler can check.
 *
 * Needs credentials, so it is skipped unless all three arguments are supplied:
 *   scripts/devicetest.sh with JELLYFIN_TEST_SERVER / JELLYFIN_TEST_KEY / JELLYFIN_TEST_USER
 *
 * A Jellyfin API key works as an access token, so no password is required.
 */
@RunWith(AndroidJUnit4::class)
class JellyfinBrowseTest {

  private lateinit var browse: JellyfinBrowse
  private var configured = false

  @Before
  fun setUp() = runTest {
    val args = InstrumentationRegistry.getArguments()
    val server = args.getString("server")
    val key = args.getString("apiKey")
    val user = args.getString("userId")
    configured = server != null && key != null && user != null
    if (!configured) return@runTest

    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val client = JellyfinClient(context, SettingsRepository(context))
    val baseUrl = if (server!!.startsWith("http")) server else "https://$server"
    client.restore(ServerSession(baseUrl, key!!, user!!, "test"))
    browse = JellyfinBrowse(client)
  }

  @Test
  fun browsesArtistsAlbumsAndTracks() = runTest {
    assumeTrue("server/apiKey/userId args not supplied", configured)

    val artists = browse.albumArtists()
    assertFalse("no album artists returned", artists.isEmpty())
    assertTrue("artist name should be populated", artists.first().name.isNotBlank())
    assertTrue("artists should be marked as album artists", artists.all { it.isAlbumArtist })

    // Walk down to an artist that actually has albums, since a library can contain
    // artists whose albums are filed under a different album-artist.
    var page: AlbumPage? = null
    for (artist in artists.take(10)) {
      val fetched = browse.albumsOfArtist(artist.id)
      if (fetched.albums.isNotEmpty()) { page = fetched; break }
    }
    assertNotNull("none of the first 10 artists had albums", page)
    val album = page!!.albums.first()
    assertTrue("album name should be populated", album.name.isNotBlank())

    // Membership drives both the online and the offline artist hierarchy, so an album
    // with no refs would be unreachable under any artist.
    assertTrue(
      "album '${album.name}' produced no artist memberships",
      page.refs.any { it.albumId == album.id },
    )
    // The synthesised artist rows are what make Downloads reachable for an album found
    // via Search or the flat Albums list, so they must be usable, not just present.
    assertFalse("album page carried no artist rows", page.artists.isEmpty())
    assertTrue(
      "synthesised artist rows must have names to sort and display by",
      page.artists.all { it.name.isNotBlank() && it.sortName.isNotBlank() },
    )

    val tracks = browse.tracksOfAlbum(album.id)
    assertFalse("album '${album.name}' returned no tracks", tracks.isEmpty())
    val track = tracks.first()
    assertTrue("track name should be populated", track.name.isNotBlank())
    assertNotNull("track should carry a duration (needed for download size estimates)", track.durationTicks)
    assertTrue("track should link back to its album", track.albumId == album.id)
    assertNotNull("track should report its source container", track.sourceContainer)

    // Ordering matters: the album screen relies on the server's disc/track sort.
    val numbered = tracks.mapNotNull { it.trackNumber }
    assertTrue("tracks should come back in ascending track order", numbered == numbered.sorted())
  }

  /**
   * An artist whose audio lives in a library Jellyfin does not classify as music.
   *
   * Such a library contains no `MusicAlbum` — the containers are plain `Folder`s holding
   * `AudioBook` items — but its artists still appear in `/Artists/AlbumArtists`. Querying
   * only `includeItemTypes=MusicAlbum` therefore listed the artist and then opened onto an
   * empty screen. Folders carry no artist metadata of their own, so the album layer has to
   * be rebuilt by grouping the artist's items on `ParentId`; this checks that the whole
   * chain still reaches playable tracks.
   */
  @Test
  fun artistOutsideAMusicLibraryStillHasAlbums() = runTest {
    assumeTrue("server/apiKey/userId args not supplied", configured)
    val artistId = InstrumentationRegistry.getArguments().getString("talksArtistId")
    assumeTrue("talksArtistId arg not supplied", artistId != null)

    val page = browse.albumsOfArtist(artistId!!)
    assertFalse("artist $artistId returned no albums", page.albums.isEmpty())
    assertTrue(
      "synthesised albums must be named to be listable",
      page.albums.all { it.name.isNotBlank() },
    )
    assertTrue(
      "every album must be filed under the artist that was browsed",
      page.albums.all { album -> page.refs.any { it.albumId == album.id && it.artistId == artistId } },
    )

    // The album ids here are folder ids, not MusicAlbum ids, so this is the step that
    // would break if tracksOfAlbum only accepted BaseItemKind.AUDIO.
    val tracks = browse.tracksOfAlbum(page.albums.first().id)
    assertFalse("album '${page.albums.first().name}' returned no tracks", tracks.isEmpty())
    assertTrue("track name should be populated", tracks.first().name.isNotBlank())
    assertNotNull("track needs a duration for download size estimates", tracks.first().durationTicks)
    assertTrue(
      "track must link back to its album or it is unreachable offline",
      tracks.all { it.albumId == page.albums.first().id },
    )
  }

  @Test
  fun searchFindsTracks() = runTest {
    assumeTrue("server/apiKey/userId args not supplied", configured)
    // Search against a term drawn from the library itself so this doesn't depend on
    // any particular content being present.
    val seed = browse.albumArtists().first().name.take(4)
    val results = browse.searchTracks(seed)
    assertTrue("search for '$seed' returned nothing", results.isNotEmpty())
  }
}
