package `in`.venusapp.timelens.data

import androidx.core.content.edit
import family.commitChecked

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URL
import java.security.KeyStore
import java.time.LocalDate
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import `in`.venusapp.timelens.platform.BackgroundTasks

internal class OnlineBackup(context: Context,
    private val transport: ((String, String, String, JSONObject?, Boolean) -> JSONObject?)? = null,
) {
    private val app = context.applicationContext
    val store = app.getSharedPreferences("online_backup", Context.MODE_PRIVATE)
    val enabled get() = store.getBoolean("enabled", false)
    val repository get() = store.getString("repository", "").orEmpty()
    val last get() = store.getString("last", null)
    val error get() = store.getString("error", null)

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keys.getKey("timelens-backup", null) as? SecretKey ?:
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder("timelens-backup",
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
    }

    private fun token(): String {
        val bytes = Base64.decode(store.getString("credential", ""), Base64.NO_WRAP)
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
        }
    }

    suspend fun connect(repo: String, credential: String) = mutex.withLock {
        require(repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) { "Enter owner/repository." }
        require(credential.isNotBlank() && credential.none { it.isWhitespace() }) { "Enter a valid GitHub token." }
        requirePrivate(repo, credential)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = Base64.encodeToString(cipher.iv + cipher.doFinal(credential.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        check(store.commitChecked { putString("repository", repo).putString("credential", encrypted)
            .putString("device", UUID.randomUUID().toString())
            .putString("next", LocalDate.now().toString()).putBoolean("enabled", true)
            .remove("error").remove("last") })
        BackgroundTasks.setup(app)
    }

    suspend fun disconnect() = mutex.withLock {
        check(store.commitChecked { clear() })
        BackgroundTasks.setup(app)
    }

    suspend fun runDue(manual: Boolean = false) = mutex.withLock {
        if (!enabled) return@withLock
        try {
            val repo = repository
            val credential = token()
            val today = LocalDate.now()
            val dates = if (manual) listOf(today.minusDays(1)) else DailyReports.dueDates(
                store.getString("next", null)?.let(LocalDate::parse), today, Preferences(app).retention)
            UsageRepository(app, Preferences(app)).use { usage ->
                for (date in dates) {
                    currentCoroutineContext().ensureActive()
                    // Recheck visibility before each upload in case the repository was made public.
                    requirePrivate(repo, credential)
                    val data = usage.dailyReport(date).render(ReportFormat.JSON)
                    val path = "timelens/${store.getString("device", "")}/$date.json"
                    val existing = request("GET", "repos/$repo/contents/$path", credential, allowMissing = true)
                    val body = JSONObject().put("message", "Save TimeLens activity for $date")
                        .put("content", Base64.encodeToString(data.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    existing?.optString("sha")?.takeIf { it.isNotEmpty() }?.let { body.put("sha", it) }
                    currentCoroutineContext().ensureActive()
                    request("PUT", "repos/$repo/contents/$path", credential, body)
                    check(store.commitChecked {
                        putString("last", date.toString()).remove("error")
                        if (!manual || store.getString("next", null) == date.toString())
                            putString("next", date.plusDays(1).toString())
                    })
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            store.edit { putString("error", e.message ?: "Backup failed. Check your connection and token.") }
        }
    }

    private fun requirePrivate(repo: String, credential: String) {
        check(request("GET", "repos/$repo", credential)!!.getBoolean("private")) {
            "Choose a private repository. Public repositories expose your activity."
        }
    }

    private fun request(method: String, path: String, credential: String,
        body: JSONObject? = null, allowMissing: Boolean = false): JSONObject? {
        transport?.let { return it(method, path, credential, body, allowMissing) }
        val connection = URL("https://api.github.com/$path").openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer $credential")
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("User-Agent", "TimeLens-Android")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            if (code == 404 && allowMissing) return null
            check(code in 200..299) { when(code) {
                401, 403 -> "GitHub denied access. Check token expiry and Contents read/write permission."
                404 -> "Repository unavailable. Check its name and token access."
                409, 422 -> "GitHub could not save the file. Check write access and repository rules."
                else -> "GitHub request failed ($code). Try again later."
            } }
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally { connection.disconnect() }
    }

    companion object { private val mutex = Mutex() }
}
