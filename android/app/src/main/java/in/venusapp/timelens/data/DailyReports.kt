package `in`.venusapp.timelens.data

import androidx.core.content.edit
import family.commitChecked

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import `in`.venusapp.timelens.platform.BackgroundTasks
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class DailyReports(context: Context) {
    private val app = context.applicationContext
    val store = app.getSharedPreferences("daily_reports", Context.MODE_PRIVATE)
    val enabled get() = store.getBoolean("enabled", false)
    val folder get() = store.getString("folder", null)?.let(Uri::parse)
    val format get() = ReportFormat.valueOf(store.getString("format", "HTML")!!)
    val lastFile get() = store.getString("lastFile", null)
    val lastUri get() = store.getString("lastUri", null)?.let(Uri::parse)
    val error get() = store.getString("error", null)
    val next get() = store.getString("next", null)?.let(LocalDate::parse)

    fun setFormat(value: ReportFormat) {
        store.edit { putString("format", value.name) }
    }

    fun setEnabled(value: Boolean) {
        require(!value || folder != null)
        store.edit { putBoolean("enabled", value)
            .putString("next", if (value) LocalDate.now().toString() else null)
            .remove("error") }
        BackgroundTasks.setup(app)
    }

    fun selectFolder(uri: Uri?) {
        val resolver = app.contentResolver
        val old = folder
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (uri != null) {
            require(DocumentsContract.isTreeUri(uri))
            resolver.takePersistableUriPermission(uri, flags)
        }
        if (old != uri) {
            store.edit { putString("folder", uri?.toString()).remove("lastFile").remove("lastUri")
                .remove("error").remove("next").putBoolean("enabled", false) }
            if (old != null) runCatching { resolver.releasePersistableUriPermission(old, flags) }
            BackgroundTasks.setup(app)
        } else store.edit { remove("error") }
    }

    // JobScheduler and a foreground resume can race. Only advance after a successful close.
    suspend fun runDue(manual: Boolean = false) {
        if (!manual && !enabled) return
        mutex.withLock {
            val tree = folder ?: return
            val type = format
            val today = LocalDate.now()
            try {
                val prefs = Preferences(app)
                val dates = if (manual) listOf(today.minusDays(1))
                    else dueDates(next, today, prefs.retention)
                if (dates.isEmpty()) return
                UsageRepository(app, prefs).use { repo ->
                    repo.forceArchive()
                    for (date in dates) {
                        currentCoroutineContext().ensureActive()
                        val content = repo.dailyReport(date)
                        currentCoroutineContext().ensureActive()
                        if (tree != folder || (!manual && (!enabled || type != format))) return
                        val (file, uri) = write(tree, "TimeLens-${date}.${type.extension}", type, content)
                        if (tree != folder) return
                        check(store.commitChecked {
                            putString("lastFile", file).putString("lastUri", uri.toString()).remove("error")
                            if (enabled && (!manual || next == date)) {
                                putString("next", date.plusDays(1).toString())
                            }
                        })
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (tree == folder) store.edit { putString("error",
                    "Couldn’t save the report. Check storage space or select the folder again.") }
            }
        }
    }

    private fun write(tree: Uri, name: String, format: ReportFormat, body: DailyReport): Pair<String, Uri> {
        val resolver = app.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        // Create a new document. Never truncate an existing file belonging to the user.
        val target = checkNotNull(DocumentsContract.createDocument(resolver, parent, format.mime, name))
        try {
            checkNotNull(resolver.openOutputStream(target, "w")).use {
                if (format == ReportFormat.XLSX) ExcelReport.write(body, it)
                else it.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(body.render(format)) }
            }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw e
        }
        val filename = runCatching {
            resolver.query(target, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: name
        return filename to target
    }

    companion object {
        private val mutex = Mutex()

        internal fun dueDates(next: LocalDate?, today: LocalDate, retention: Int): List<LocalDate> {
            if (next == null) return emptyList()
            val first = maxOf(next, today.minusDays(retention.toLong() - 1))
            return generateSequence(first) { it.plusDays(1) }.takeWhile { it < today }.take(7).toList()
        }
    }
}
