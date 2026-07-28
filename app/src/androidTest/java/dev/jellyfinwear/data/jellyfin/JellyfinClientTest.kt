package dev.jellyfinwear.data.jellyfin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.jellyfinwear.data.settings.SettingsRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on the watch against a real Jellyfin server.
 *
 * The server address comes from an instrumentation argument so no host is baked in:
 *   ./gradlew :app:connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.server=jellyfin.example.net
 *
 * These tests are skipped when no `server` argument is supplied, so a plain
 * `connectedCheck` on a machine with no server reachable still passes.
 */
@RunWith(AndroidJUnit4::class)
class JellyfinClientTest {

  private lateinit var client: JellyfinClient
  private var server: String? = null

  @Before
  fun setUp() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    server = InstrumentationRegistry.getArguments().getString("server")
    val context = instrumentation.targetContext
    client = JellyfinClient(context, SettingsRepository(context))
  }

  /** Bare hostnames must expand to https first, then plain http, then Jellyfin's 8096. */
  @Test
  fun candidateUrls_expandsBareHostname() {
    assertEquals(
      listOf("https://example.net", "http://example.net", "http://example.net:8096"),
      client.candidateUrls("example.net"),
    )
  }

  @Test
  fun candidateUrls_respectsExplicitScheme() {
    assertEquals(listOf("http://example.net:8096"), client.candidateUrls("http://example.net:8096/"))
  }

  @Test
  fun candidateUrls_rejectsBlank() {
    assertTrue(client.candidateUrls("   ").isEmpty())
  }

  /**
   * Regression test for the crash where the first real API call died with
   * NoClassDefFoundError: org/slf4j/LoggerFactory — the Jellyfin SDK's android
   * kotlin-logging artifact needs an slf4j binding that its POM does not declare.
   * Any successful round trip through the SDK's OkHttp layer covers it.
   */
  @Test
  fun probe_reachesRealServer() = runTest {
    val host = server ?: return@runTest
    val result = client.probe(host)
    assertTrue("probe failed: ${result.exceptionOrNull()?.message}", result.isSuccess)
    val probe = result.getOrThrow()
    assertTrue("no version reported", probe.version.isNotBlank())
    assertTrue("base url should carry a scheme", probe.baseUrl.startsWith("http"))
  }

  @Test
  fun probe_failsOnUnreachableHost() = runTest {
    val result = client.probe("no-such-host.invalid")
    assertTrue("expected failure for an unresolvable host", result.isFailure)
  }
}
