package `in`.venusapp.timelens.data

import androidx.core.content.edit

import android.content.Context
import `in`.venusapp.timelens.domain.Session
import org.json.JSONArray

/** Local current-day intervals. Never store media titles, URLs or notification text.
 * A checkpoint is the furthest confirmed end if the process dies. */
internal object PlaybackHistory {
    private val live = mutableMapOf<String, Long>()
    private fun store(c: Context) = c.getSharedPreferences("playback_intervals", 0)
    private fun rows(c: Context): List<Session> {
        val json = JSONArray(store(c).getString("rows", "[]"))
        return List(json.length()) { index ->
            val entry = json.getJSONArray(index)
            Session(entry.getString(0), entry.getLong(1), entry.getLong(2))
        }
    }

    @Synchronized fun update(c: Context, playing: Set<String>, now: Long) {
        if (playing.isEmpty() && live.isEmpty()) return
        val day = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
        val start = day.toLocalDate().atStartOfDay(day.zone).toInstant().toEpochMilli()
        val saved = rows(c).filter { it.end > start && it.start <= now }.toMutableList()
        for ((pkg, since) in live) {
            val from = maxOf(start, since)
            if (from >= now) continue
            val index = saved.indexOfLast { it.app == pkg }
            if (index >= 0 && saved[index].end == from)
                saved[index] = saved[index].copy(end = now)
            else saved += Session(pkg, from, now)
        }
        live.clear()
        playing.forEach { live[it] = now }
        val json = JSONArray()
        saved.forEach { json.put(JSONArray().put(it.app).put(it.start).put(it.end)) }
        store(c).edit { putString("rows", json.toString()) }
    }

    @Synchronized fun read(c: Context, from: Long, now: Long) =
        rows(c).filter { it.end > from } + live.map { (pkg, start) -> Session(pkg, start, now) }
}
