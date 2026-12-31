package `in`.venusapp.timelens.data

import family.stagedEditor

import androidx.core.content.edit
import family.commitChecked

import android.content.Context
import android.net.Uri
import android.provider.Settings
import android.os.Build
import java.security.MessageDigest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.File
import java.io.OutputStream
import java.net.URL
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject
import `in`.venusapp.timelens.platform.BackgroundTasks

/** All calls are made on IO. No Google credential is persisted by TimeLens. */
// Keep the existing app-signature + user scoped ID for restore after reinstall.
// Only the per-Drive-owner digest is sent to Drive, never the underlying Android ID.
internal class DriveSync(
    context: Context,
    private val testStorage: DriveStorage? = null,
    @Suppress("HardwareIds") private val deviceId: String? = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID),
    stateName: String = "drive_sync",
) {
    private val app = context.applicationContext
    val state = app.getSharedPreferences(stateName, Context.MODE_PRIVATE)
    val enabled get() = state.contains("account")
    val last get() = state.getLong("last", 0)
    val pendingRestore get() = state.getBoolean("restore", false)
    val request get() = AuthorizationRequest.builder().setRequestedScopes(
        listOf(Scope("https://www.googleapis.com/auth/drive.file"))).apply {
        // Pin silent renewals to the account that consented, including on multi-account devices.
        val email = state.getString("name", null)
        if (email != null && '@' in email) setAccount(android.accounts.Account(email, "com.google"))
    }.build()

    val deviceName get() = state.getString("deviceName", null) ?: defaultName
    val folderName get() = state.getString("folderName", null)

    // A label is editable and may be shared by several devices. Only the scoped key identifies a backup.
    private fun deviceKey(owner: String): String {
        check(!deviceId.isNullOrBlank()) { "Device identity unavailable" }
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("timelens-drive-v1/$owner/$deviceId".toByteArray())
        return bytes.take(16).joinToString("") { "%02x".format(it) }
    }

    private fun deviceFolder(api: DriveStorage, owner: String, name: String, rename: Boolean = false): DriveFolder {
        val key = deviceKey(owner)
        require(validName(name))
        return api.folder(null, "device-$key", "TimeLens - ${name.trim()} (${key.take(6)})", rename)
    }

    private fun rememberFolder(edit: android.content.SharedPreferences.Editor, folder: DriveFolder) =
        edit.putString("folder", folder.id).putString("folderName", folder.name)
            .putString("deviceName", folder.name.removePrefix("TimeLens - ").substringBeforeLast(" (").takeIf(::validName)
                ?: defaultName)

    fun rename(name: String) = synchronized(lock) {
        val api = checkedFiles()
        val folder = deviceFolder(api, state.getString("account", null)!!, name, rename = true)
        check(state.commitChecked { rememberFolder(this, folder) })
    }

    private fun token(): String {
        val result = Tasks.await(Identity.getAuthorizationClient(app).authorize(request), 45, TimeUnit.SECONDS)
        return result.accessToken ?: error("Reconnect Google Drive")
    }

    fun connect(token: String, name: String = deviceName) = synchronized(lock) {
        val api = testStorage ?: DriveFiles(token)
        val user = api.user()
        val owner = user.getString("permissionId")
        val folder = deviceFolder(api, owner, name)
        val existing = api.find(folder.id, "history")
        val same = owner == state.getString("account", null) && folder.id == state.getString("folder", null)
        val edit = state.stagedEditor()
        if (!same) edit.clear().putString("next", LocalDate.now().minusDays(1).toString())
        check(rememberFolder(edit, folder).putString("account", owner)
            .putString("name", user.optString("emailAddress", "Google Drive"))
            .putBoolean("restore", existing != null && (!same || pendingRestore || existing != state.getString("file",null)))
            .putString("file", existing).remove("error").commit())
        BackgroundTasks.setup(app)
    }

    fun disconnect() = synchronized(lock) {
        check(state.commitChecked { clear() })
        BackgroundTasks.setup(app)
    }

    private fun checkedFiles(): DriveStorage {
        val api = testStorage ?: DriveFiles(token())
        check(api.user().getString("permissionId") == state.getString("account", null))
        return api
    }

    private fun currentFolder(api: DriveStorage): String {
        val folder = deviceFolder(api, state.getString("account", null)!!, deviceName)
        if (folder.id != state.getString("folder", null)) {
            // Older single-device builds used flat files. Leave those intact and never adopt
            // another installation's file based solely on the Google account.
            check(state.commitChecked { rememberFolder(this, folder).remove("file").remove("last").remove("report") })
        }
        return folder.id
    }

    fun restore() = synchronized(lock) {
        val api = checkedFiles()
        val id = checkNotNull(api.find(currentFolder(api), "history"))
        val file = File.createTempFile("restore", ".gz", app.cacheDir)
        try {
            api.download(id, file)
            file.inputStream().use { HistoryBackup(app).restoreStream(it, Preferences(app)) }
            check(state.commitChecked { putString("file",id).remove("restore").remove("error") })
        } finally { file.delete() }
    }

    fun runDue(manual: Boolean = false) = synchronized(lock) {
        if (!enabled || pendingRestore) return@synchronized
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val prefs = Preferences(app)
        val dates = DailyReports.dueDates(state.getString("next", null)?.let(LocalDate::parse), today, prefs.retention)
        if (!manual && dates.isEmpty() && now - last in 0 until 6 * 3600000L) return@synchronized
        try {
            val api = checkedFiles()
            val parent = currentFolder(api)
            val old = api.find(parent, "history")
            if (old != null && old != state.getString("file",null)) {
                state.edit { putBoolean("restore", true) }
                return@synchronized
            }
            val file = File.createTempFile("drive", ".tmp", app.cacheDir)
            try {
                UsageRepository(app, prefs).use { usage ->
                    usage.forceArchive()
                    file.outputStream().use { HistoryBackup(app).write(it, prefs) }
                    val saved = api.upload(parent, "history","TimeLens-history.gz","application/gzip",file,old)
                    check(state.commitChecked { putString("file",saved).putLong("last",now) })
                    val months = mutableMapOf<String, String>()
                    for (date in dates) {
                        val month = java.time.YearMonth.from(date).toString()
                        val monthId = months.getOrPut(month) {
                            api.folder(parent, "month-$month", month).id
                        }
                        val dayId = api.folder(monthId, "day-$date", date.toString()).id
                        val key = "daily-$date"
                        // Completed reports are immutable. A retry or reinstall must not replace
                        // a good report with an incomplete local reconstruction.
                        if (api.find(dayId, key) == null) {
                            val report = usage.dailyReport(date)
                            file.outputStream().use { ExcelReport.write(report, it) }
                            api.upload(dayId, key, "TimeLens-$date.xlsx", ExcelReport.MIME, file, null)
                        }
                        check(state.commitChecked {
                            putString("report",date.toString())
                            putString("next",date.plusDays(1).toString())
                        })
                    }
                    state.edit { remove("error") }
                }
            } finally { file.delete() }
        } catch (e: Exception) {
            state.edit { putString("error","Sync incomplete. Check connectivity, Drive storage and account access.") }
            throw e
        }
    }

    companion object {
        private val lock = Any()
        fun validName(value: String) = value.trim().length in 1..48 &&
            value.trim() !in setOf(".", "..") && value.none { it.isISOControl() || it in "/\\" }
        val defaultName = Build.MODEL.orEmpty().trim().take(48).takeIf(::validName) ?: "Android"
    }
}

internal data class DriveFolder(val id: String, val name: String)

internal interface DriveStorage {
    fun user(): JSONObject
    fun folder(parent: String?, key: String, name: String, rename: Boolean = false): DriveFolder
    fun find(parent: String, key: String): String?
    fun download(id: String, file: File)
    fun upload(parent: String, key: String, name: String, type: String, file: File, existing: String?): String
}

internal class DriveFiles(private val token: String) : DriveStorage {
    private fun call(path: String, method: String = "GET", mime: String? = null,
        destination: File? = null, write: ((OutputStream) -> Unit)? = null): JSONObject {
        val connection = URL("https://www.googleapis.com/$path").openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 45000
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (write != null) {
                connection.doOutput = true
                connection.setChunkedStreamingMode(65536)
                connection.setRequestProperty("Content-Type", mime!!)
                connection.outputStream.buffered().use(write)
            }
            check(connection.responseCode in 200..299) { "Drive request failed (${connection.responseCode})" }
            return connection.inputStream.use { input ->
                if (destination == null) JSONObject(input.bufferedReader().readText())
                else {
                    destination.outputStream().use { input.copyTo(it) }
                    JSONObject()
                }
            }
        } finally { connection.disconnect() }
    }

    override fun user() = call("drive/v3/about?fields=user(permissionId,emailAddress)").getJSONObject("user")

    private fun lookup(parent: String?, key: String): JSONObject? {
        require(key.matches(Regex("[a-z0-9-]+")))
        val location = parent?.let {
            require(it.matches(Regex("[A-Za-z0-9_-]+")))
            " and '$it' in parents"
        }.orEmpty()
        val q = Uri.encode("trashed=false and 'me' in owners and appProperties has { key='timelens' and value='$key' }$location")
        val page = call("drive/v3/files?q=$q&fields=nextPageToken,incompleteSearch,files(id,name,mimeType,shared)&pageSize=2")
        check(!page.optBoolean("incompleteSearch") && !page.has("nextPageToken"))
        val files = page.getJSONArray("files")
        if (files.length() == 0) return null
        check(files.length() == 1 && !files.getJSONObject(0).getBoolean("shared"))
        return files.getJSONObject(0)
    }

    override fun find(parent: String, key: String): String? =
        lookup(parent, key)?.also { check(it.getString("mimeType") != FOLDER) }?.getString("id")

    private fun metadata(name: String, type: String, key: String, parent: String?) =
        JSONObject().put("name", name).put("mimeType", type)
            .put("appProperties", JSONObject().put("timelens", key))
            .apply { if (parent != null) put("parents",org.json.JSONArray().put(parent)) }

    override fun folder(parent: String?, key: String, name: String, rename: Boolean): DriveFolder {
        val current = lookup(parent, key)
        val fields = "fields=id,name,mimeType,shared"
        val row = when {
            current == null -> call("drive/v3/files?$fields", "POST", "application/json") {
                it.write(metadata(name, FOLDER, key, parent).toString().toByteArray())
            }
            current.getString("mimeType") != FOLDER -> error("Unexpected file type")
            rename && name != current.getString("name") ->
                call("drive/v3/files/${Uri.encode(current.getString("id"))}?$fields", "PATCH", "application/json") {
                    it.write(JSONObject().put("name",name).toString().toByteArray())
                }
            else -> current
        }
        check(!row.getBoolean("shared"))
        return DriveFolder(row.getString("id"), row.getString("name"))
    }

    private companion object { const val FOLDER = "application/vnd.google-apps.folder" }

    override fun download(id: String, file: File) {
        call("drive/v3/files/${Uri.encode(id)}?alt=media", destination = file)
    }

    override fun upload(parent: String, key: String, name: String, type: String, file: File, existing: String?): String {
        val base = "upload/drive/v3/files"
        if (existing != null) return call("$base/${Uri.encode(existing)}?uploadType=media&fields=id","PATCH",type) { output ->
            file.inputStream().use { it.copyTo(output) }
        }.getString("id")
        val boundary = UUID.randomUUID().toString()
        val metadata = metadata(name, type, key, parent)
        return call("$base?uploadType=multipart&fields=id","POST","multipart/related; boundary=$boundary") { output ->
            output.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n--$boundary\r\nContent-Type: $type\r\n\r\n".toByteArray())
            file.inputStream().use { it.copyTo(output) }
            output.write("\r\n--$boundary--\r\n".toByteArray())
        }.getString("id")
    }
}
