package `in`.venusapp.timelens.data

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DriveSyncTest {
    private class Storage : DriveStorage {
        var owner = "demo"
        val files = mutableMapOf<String, ByteArray>()
        val folders = mutableMapOf<String, DriveFolder>()
        var writes = 0
        var failWorkbook = false
        var downloaded: String? = null
        override fun user() = JSONObject().put("permissionId",owner)
        override fun folder(parent: String?, key: String, name: String, rename: Boolean): DriveFolder {
            val id = if (parent == null) key else "$parent/$key"
            if (rename || id !in folders) folders[id] = DriveFolder(id,name)
            return folders.getValue(id)
        }
        override fun find(parent: String, key: String) = "$parent/$key".takeIf { it in files }
        override fun download(id: String, file: File) {
            downloaded = id
            file.writeBytes(files.getValue(id))
        }
        override fun upload(parent: String, key: String, name: String, type: String, file: File, existing: String?): String {
            check(existing == find(parent,key))
            if (failWorkbook && key.startsWith("daily")) error("offline")
            val id = "$parent/$key"
            files[id] = file.readBytes()
            writes++
            return id
        }
    }

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun client(storage: Storage, id: String) = DriveSync(app,storage,id,"test_sync_$id")

    @Test fun oneBackupDailyWorkbooksRetryAndAccountChange() {
        val storage = Storage()
        val sync = client(storage, "phone")
        sync.disconnect()
        try {
            sync.connect("test","User1")
            storage.failWorkbook = true
            assertTrue(runCatching { sync.runDue() }.isFailure)
            val folder = sync.state.getString("folder",null)!!
            assertEquals(setOf("$folder/history"), storage.files.keys)
            storage.failWorkbook = false
            sync.runDue()
            val date = LocalDate.now().minusDays(1)
            val month = date.toString().take(7)
            assertEquals(setOf("$folder/history","$folder/month-$month/day-$date/daily-$date"),storage.files.keys)
            assertEquals(month,storage.folders["$folder/month-$month"]!!.name)
            assertEquals(date.toString(),storage.folders["$folder/month-$month/day-$date"]!!.name)
            val writes = storage.writes
            sync.runDue()
            assertEquals(writes, storage.writes)
            sync.runDue(true)
            assertEquals(writes + 1, storage.writes)
            storage.owner = "different"
            assertTrue(runCatching { sync.runDue(true) }.isFailure)
            assertEquals(writes + 1, storage.writes)
        } finally { sync.disconnect() }
    }

    @Test fun twoDevicesSameGoogleAccountRenameAndRestoreIndependently() {
        val storage = Storage()
        val phone = client(storage,"phone")
        val tablet = client(storage,"tablet")
        phone.disconnect()
        tablet.disconnect()
        try {
            phone.connect("test","User1")
            phone.runDue()
            val phoneFile = phone.state.getString("file",null)!!
            val phoneData = storage.files.getValue(phoneFile)
            tablet.connect("test","User2")
            assertFalse(tablet.pendingRestore)
            tablet.runDue()
            val tabletFile = tablet.state.getString("file",null)!!
            assertNotEquals(phoneFile,tabletFile)
            assertEquals(4,storage.files.size)
            assertEquals(2,storage.files.keys.count { it.endsWith("/history") })
            val tabletData = storage.files.getValue(tabletFile)
            assertTrue(phone.folderName!!.contains("User1"))
            assertTrue(tablet.folderName!!.contains("User2"))
            tablet.rename("User1")
            assertNotEquals(phone.folderName,tablet.folderName)
            assertEquals("User1",tablet.deviceName)
            assertSame(phoneData,storage.files.getValue(phoneFile))
            phone.disconnect()
            phone.connect("test","Fresh name")
            assertTrue(phone.pendingRestore)
            phone.runDue(true)
            assertSame(phoneData,storage.files.getValue(phoneFile))
            phone.restore()
            assertEquals(phoneFile,storage.downloaded)
            assertFalse(phone.pendingRestore)
            phone.runDue(true)
            assertEquals(4,storage.files.size)
            assertSame(tabletData,storage.files.getValue(tabletFile))
            assertEquals(6,storage.folders.size)
        } finally { phone.disconnect(); tablet.disconnect() }
    }

    @Test fun oldFlatFilesAreNeverClaimedByNewDevices() {
        val storage = Storage()
        val legacy = byteArrayOf(1,2,3)
        storage.files["history"] = legacy
        val client = client(storage,"legacy")
        client.disconnect()
        try {
            client.state.edit().putString("account","demo").putString("file","history")
                .putString("next",LocalDate.now().toString()).commit()
            client.runDue(true)
            assertSame(legacy,storage.files.getValue("history"))
            assertNotEquals("history",client.state.getString("file",null))
            assertEquals(2,storage.files.size)
        } finally { client.disconnect() }
    }
}
