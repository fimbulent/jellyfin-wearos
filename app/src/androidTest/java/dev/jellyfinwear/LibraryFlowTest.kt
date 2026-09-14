package dev.jellyfinwear

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.jellyfinwear.data.jellyfin.JellyfinUrls
import dev.jellyfinwear.data.settings.AudioFormat
import dev.jellyfinwear.data.settings.ServerSession
import dev.jellyfinwear.data.settings.isJellyfinUserId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end exercise of the real data path on the watch: sign in, refresh the library
 * into Room, read it back, and build the URLs playback and downloading depend on.
 *
 * Seeds a session from an API key (Jellyfin accepts one as an access token). This writes
 * to the same settings store as the real app, so whatever session was there beforehand is
 * put back afterwards; only on a watch that was not signed in does the test session stay,
 * which is handy for driving the UI by hand. `userId` must be the user's GUID, not the
 * username: the server binds it as a Guid and answers 400 to anything else, and a
 * username left behind here once broke every transcoded download on a real watch.
 *
 * Skipped unless server/apiKey/userId arguments are supplied.
 */
@RunWith(AndroidJUnit4::class)
class LibraryFlowTest {

  private lateinit var container: AppContainer
  private var configured = false
  private lateinit var baseUrl: String

  /** The session the app had before the test replaced it; restored in [tearDown]. */
  private var previous: ServerSession? = null
  private var seeded = false

  @Before
  fun setUp() = runTest {
    val args = InstrumentationRegistry.getArguments()
    val server = args.getString("server")
    val key = args.getString("apiKey")
    val user = args.getString("userId")
    configured = server != null && key != null && user != null
    if (!configured) return@runTest

    assertTrue(
      "userId must be the user's GUID (Dashboard → Users → the id in the URL), was '$user'",
      isJellyfinUserId(user!!),
    )

    val context = InstrumentationRegistry.getInstrumentation().targetContext
    container = (context.applicationContext as JellyfinWearApp).container
    baseUrl = if (server!!.startsWith("http")) server else "https://$server"

    previous = container.settings.session.first()
    val session = ServerSession(baseUrl, key!!, user, "test")
    container.settings.saveSession(session)
    seeded = true
    container.jellyfin.restore(session)
  }

  @After
  fun tearDown() = runTest {
    val prior = previous
    if (!seeded || prior == null) return@runTest
    container.settings.saveSession(prior)
    container.jellyfin.restore(prior)
  }

  @Test
  fun refreshesLibraryIntoRoomAndBuildsPlayableUrls() = runTest {
    assumeTrue("server/apiKey/userId args not supplied", configured)
    val library = container.library

    assertTrue("artist refresh failed", library.refreshAlbumArtists().isSuccess)
    val artists = library.albumArtists().first()
    assertFalse("Room holds no artists after refresh", artists.isEmpty())

    // Descend until we find an artist that actually has albums with tracks.
    var albumId: String? = null
    for (artist in artists.take(10)) {
      assertTrue(library.refreshAlbums(artist.id).isSuccess)
      val albums = library.albums(artist.id).first()
      if (albums.isNotEmpty()) { albumId = albums.first().id; break }
    }
    assertNotNull("no albums cached for the first 10 artists", albumId)

    assertTrue("track refresh failed", library.refreshTracks(albumId!!).isSuccess)
    val tracks = library.tracks(albumId).first()
    assertFalse("Room holds no tracks after refresh", tracks.isEmpty())

    val track = tracks.first()

    // Refreshing metadata must never disturb download state. upsertTracks deliberately
    // inserts-or-ignores and then updates only the metadata columns, because a plain
    // REPLACE would reset downloadState/downloadPath and orphan every downloaded file.
    //
    // Asserted as an invariant across a second refresh rather than by expecting a specific
    // state: this runs against the real on-device database, where any album may legitimately
    // already be downloaded.
    val before = tracks.associate { it.id to Pair(it.downloadState, it.downloadPath) }
    assertTrue("second track refresh failed", library.refreshTracks(albumId).isSuccess)
    val after = library.tracks(albumId).first()
      .associate { it.id to Pair(it.downloadState, it.downloadPath) }
    assertEquals("refreshing metadata changed download state", before, after)

    val config = library.urlConfig()
    assertNotNull("url config unavailable despite a saved session", config)

    // Transcoded streaming must go to HLS: a progressive transcode answers Range with a
    // full 200, so ExoPlayer could not seek within one.
    val streamUrl = JellyfinUrls.streamUrl(config!!, track.id, AudioFormat.OPUS, 128_000)
    assertTrue("transcoded stream should be HLS, was: $streamUrl", streamUrl.contains("main.m3u8"))

    // Downloads go progressive, and must claim only the target container so the server
    // is forced to transcode rather than handing back the original FLAC.
    val downloadUrl = JellyfinUrls.downloadUrl(config, track.id, AudioFormat.OPUS, 128_000)
    assertTrue("download should use /universal, was: $downloadUrl", downloadUrl.contains("/universal"))
    assertTrue("download must force the container", downloadUrl.contains("container=ogg"))
    assertTrue("download must be progressive", downloadUrl.contains("transcodingProtocol=http"))

    // Original quality keeps the static endpoint, which does honour Range.
    val original = JellyfinUrls.streamUrl(config, track.id, AudioFormat.ORIGINAL, 0)
    assertTrue("original should use the static endpoint", original.contains("static=true"))

    val estimate = JellyfinUrls.estimatedBytes(track.durationTicks, 128_000)
    assertNotNull("size estimate needed for download progress", estimate)
    assertTrue("size estimate looks implausible: $estimate", estimate!! > 100_000)
  }

  @Test
  fun storageReportsPlausibleNumbers() {
    assumeTrue("server/apiKey/userId args not supplied", configured)
    val info = container.storage.read()
    assertTrue("total bytes should be positive", info.totalBytes > 0)
    assertTrue("available should not exceed total", info.availableBytes <= info.totalBytes)
    assertTrue("downloads size should be non-negative", info.downloadsBytes >= 0)
  }
}
