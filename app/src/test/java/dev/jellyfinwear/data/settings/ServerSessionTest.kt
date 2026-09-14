package dev.jellyfinwear.data.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSessionTest {

  @Test
  fun `accepts the dashed uuid the sdk produces`() {
    assertTrue(isJellyfinUserId("6ab4a8ee-1c34-4c8b-9f02-3a0c1d2e4f56"))
    assertTrue(isJellyfinUserId("6AB4A8EE-1C34-4C8B-9F02-3A0C1D2E4F56"))
  }

  @Test
  fun `accepts the undashed form jellyfin uses in its own urls`() {
    assertTrue(isJellyfinUserId("6ab4a8ee1c344c8b9f023a0c1d2e4f56"))
  }

  @Test
  fun `rejects a username or anything else`() {
    // The exact shape of the regression: the instrumented tests were once run with the
    // username, which the server answers with 400 on every user-scoped request.
    assertFalse(isJellyfinUserId("john"))
    assertFalse(isJellyfinUserId(""))
    assertFalse(isJellyfinUserId("6ab4a8ee-1c34-4c8b-9f02"))
    assertFalse(isJellyfinUserId(" 6ab4a8ee-1c34-4c8b-9f02-3a0c1d2e4f56"))
  }

  @Test
  fun `a session cannot be built around a bad user id`() {
    assertThrows(IllegalArgumentException::class.java) {
      ServerSession("https://example", "token", "john", "test")
    }
  }
}
