package `in`.venusapp.timelens.data

import androidx.core.database.sqlite.transaction

import androidx.core.net.toUri

import androidx.core.content.edit
import family.commitChecked

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import `in`.venusapp.timelens.domain.Session
import `in`.venusapp.timelens.domain.WebAddress
import java.io.*
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Only analytics travel with a snapshot. Credentials and permissions stay on the device. */
internal class HistoryBackup(private val context: Context) {
    private val resolver = context.contentResolver
    private val config = context.getSharedPreferences("history_backup", Context.MODE_PRIVATE)
    val enabled get() = config.contains("folder")
    val last get() = config.getLong("last", 0)
    val failed get() = config.getBoolean("failed", false)

    fun select(tree: Uri?) = synchronized(lock) {
        if (tree != null) resolver.takePersistableUriPermission(tree,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        check(config.commitChecked { clear().putString("folder", tree?.toString()) })
    }

    fun save(manual: Boolean = false) = synchronized(lock) {
        val tree = config.getString("folder", null)?.let(Uri::parse) ?: return@synchronized
        val now = System.currentTimeMillis()
        if (!manual && now - last in 0 until 6 * 3600000L) return@synchronized
        val file = File.createTempFile("history", ".gz", context.cacheDir)
        try {
            val prefs = Preferences(context)
            UsageRepository(context, prefs).use { it.forceArchive() }
            file.outputStream().use { write(it, prefs) }
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val target = checkNotNull(DocumentsContract.createDocument(resolver, parent,
                "application/gzip", "TimeLens-history-$now.gz"))
            try {
                checkNotNull(resolver.openOutputStream(target)).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                }
                val expired = config.getString("older", null)
                check(config.commitChecked { putString("older", config.getString("latest", null))
                    .putString("latest", target.toString()).putLong("last", now).remove("failed") })
                // Rotate only the two files this installation created in this folder.
                if (expired != null) runCatching { DocumentsContract.deleteDocument(resolver, expired.toUri()) }
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, target) }
                throw e
            }
        } catch (e: Exception) {
            config.edit { putBoolean("failed", true) }
            throw e
        } finally { file.delete() }
    }

    internal fun write(output: OutputStream, prefs: Preferences) = synchronized(ActivityStore.lock) {
        val now = System.currentTimeMillis()
        val from = cutoff(prefs)
        DataOutputStream(BufferedOutputStream(GZIPOutputStream(output))).use { out ->
            out.writeUTF("TimeLens.history.2")
            out.writeLong(now)
            ActivityStore(context).use { store ->
                store.read(from, now).forEach { out.visit(1, it) }
                store.signals(from, now).forEach {
                    out.writeByte(6)
                    out.writeLong(it.start)
                    out.writeLong(it.end)
                    out.writeUTF(it.app)
                    out.writeByte(it.flags)
                }
                val args = arrayOf(from.toString(), now.toString())
                val db = store.readableDatabase
                db.rawQuery("SELECT at,app FROM taps WHERE at>=? AND at<?", args).use {
                    while (it.moveToNext()) {
                        out.writeByte(2)
                        out.writeLong(it.getLong(0))
                        out.writeUTF(it.getString(1))
                    }
                }
                db.rawQuery("SELECT at,app,reason FROM block_events WHERE at>=? AND at<?", args).use {
                    while (it.moveToNext()) {
                        out.writeByte(3)
                        out.writeLong(it.getLong(0))
                        out.writeUTF(it.getString(1))
                        out.writeUTF(it.getString(2))
                    }
                }
                db.rawQuery("SELECT start,end,completed FROM focus_sessions WHERE end>=? AND end<=?", args).use {
                    while (it.moveToNext()) {
                        out.writeByte(4)
                        out.writeLong(it.getLong(0))
                        out.writeLong(it.getLong(1))
                        out.writeBoolean(it.getInt(2) == 1)
                    }
                }
            }
            SiteStore(context).use { sites -> sites.read(from, now).forEach { out.visit(5, it) } }
            out.writeByte(0)
        }
    }

    private fun DataOutputStream.visit(kind: Int, row: Session) {
        writeByte(kind)
        writeUTF(row.app)
        writeLong(row.start)
        writeLong(row.end)
    }

    fun restore(uri: Uri) = synchronized(lock) {
        checkNotNull(resolver.openInputStream(uri)).use { restoreStream(it, Preferences(context)) }
    }

    internal fun restoreStream(input: InputStream, prefs: Preferences) = synchronized(ActivityStore.lock) {
        val from = cutoff(prefs)
        val excluded = prefs.excluded
        DataInputStream(BufferedInputStream(GZIPInputStream(input))).use { data ->
            require(data.readUTF() in setOf("TimeLens.history.1", "TimeLens.history.2"))
            val until = data.readLong()
            require(until in from..System.currentTimeMillis())
            ActivityStore(context).use { store ->
                SiteStore(context).use { sites ->
                    val db = store.writableDatabase
                    val web = sites.writableDatabase
                    db.beginTransaction()
                    try {
                        web.transaction {
                            var count = 0
                            var previousEnd = 0L
                            while (true) {
                                require(++count <= 5_000_000)
                                when (val kind = data.readUnsignedByte()) {
                                    0 -> break
                                    1, 5 -> {
                                        val app = data.readUTF()
                                        val start = data.readLong()
                                        val end = data.readLong()
                                        require(app.length in 1..512 && start >= 0 && end in (start + 1)..until)
                                        if (kind == 1) {
                                            require(start >= previousEnd)
                                            previousEnd = end
                                            if (end > from && app !in excluded) {
                                                val row = Session(app, maxOf(from, start), end)
                                                store.replaceRange(row.start, end, listOf(row))
                                            }
                                        } else if (end > from) {
                                            require(WebAddress.host(app) == app)
                                            web.execSQL("INSERT OR IGNORE INTO sites(host,start,end) VALUES(?,?,?)",
                                                arrayOf(app, maxOf(start, from), end))
                                        }
                                    }
                                    2, 3 -> {
                                        val at = data.readLong()
                                        val app = data.readUTF()
                                        val reason = if (kind == 3) data.readUTF() else ""
                                        require(at <= until && app.length in 1..512 && reason.length <= 2048)
                                        if (at < from || app in excluded) continue
                                        if (kind == 2) store.recordTap(at, app)
                                        else db.execSQL("INSERT INTO block_events(app,at,reason) SELECT ?,?,? WHERE NOT EXISTS (SELECT 1 FROM block_events WHERE app=? AND at=?)",
                                            arrayOf(app, at, reason, app, at))
                                    }
                                    4 -> {
                                        val start = data.readLong()
                                        val end = data.readLong()
                                        val done = if (data.readBoolean()) 1 else 0
                                        require(start >= 0 && end in start..until)
                                        if (end >= from) db.execSQL("INSERT INTO focus_sessions(start,end,completed) SELECT ?,?,? WHERE NOT EXISTS (SELECT 1 FROM focus_sessions WHERE start=? AND end=?)",
                                            arrayOf<Any>(start, end, done, start, end))
                                    }
                                    6 -> {
                                        val start = data.readLong()
                                        val end = data.readLong()
                                        val app = data.readUTF()
                                        val flags = data.readUnsignedByte()
                                        require(start >= 0 && end > start && end <= until && app.length in 1..512 && flags <= 7)
                                        if (end > from && app !in excluded)
                                            db.execSQL("INSERT OR IGNORE INTO signals VALUES(?,?,?,?)",
                                                arrayOf(maxOf(from,start),end,app,flags))
                                    }
                                    else -> error("Unknown record")
                                }
                            }
                            require(data.read() == -1) // Verify the gzip checksum before committing.
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                }
            }
            // Re-importing partial Android logs must not erase restored sessions.
            prefs.since = maxOf(prefs.since, until)
        }
    }

    private fun cutoff(prefs: Preferences) = LocalDate.now().minusDays(prefs.retention - 1L)
        .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    companion object { private val lock = Any() }
}
