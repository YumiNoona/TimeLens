package `in`.venusapp.timelens.data

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class OnlineBackupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun publicRepositoryIsRejectedBeforeStoringToken() = runBlocking {
        val backup = OnlineBackup(context) { _, _, _, _, _ -> JSONObject().put("private", false) }
        backup.disconnect()
        try {
            backup.connect("test/public", "fake-test-token")
            fail("Public repository accepted")
        } catch (_: IllegalStateException) {}
        assertFalse(backup.enabled)
        assertFalse(backup.store.contains("credential"))
    }

    @Test fun uploadsOnceAndStopsWhenVisibilityChanges() = runBlocking {
        var privateRepo = true
        var writes = 0
        val backup = OnlineBackup(context) { method, path, _, body, _ ->
            when {
                path == "repos/test/private" -> JSONObject().put("private", privateRepo)
                method == "GET" -> null
                else -> {
                    assertTrue(path.endsWith(".json"))
                    assertNotNull(body?.getString("content"))
                    writes++
                    JSONObject()
                }
            }
        }
        backup.disconnect()
        try {
            backup.connect("test/private", "fake-test-token")
            assertTrue(backup.enabled)
            assertFalse(backup.store.getString("credential", "")!!.contains("fake-test-token"))
            backup.store.edit().putString("next", LocalDate.now().minusDays(1).toString()).commit()
            backup.runDue()
            assertEquals(1, writes)
            backup.runDue()
            assertEquals(1, writes)
            privateRepo = false
            backup.runDue(manual = true)
            assertEquals(1, writes)
            assertNotNull(backup.error)
        } finally { backup.disconnect() }
        assertFalse(backup.store.contains("credential"))
    }
}
