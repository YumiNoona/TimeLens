package `in`.venusapp.timelens.data

import `in`.venusapp.timelens.domain.Session
import `in`.venusapp.timelens.domain.UsageAnalytics
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

enum class ReportFormat(val extension: String, val mime: String) {
    HTML("html", "text/html"), JSON("json", "application/json"), XLSX("xlsx", ExcelReport.MIME)
}

internal data class DailyReport(
    val day: DayUsage,
    val sites: List<Session>,
    val blocks: Int,
    val focus: Int,
    val zone: ZoneId,
    val signals: List<Signal> = emptyList(),
    val events: List<BlockEvent> = emptyList(),
    val calls: CallHistory? = null,
) {
    private val hourly = UsageAnalytics.hourly(day.sessions, day.date, zone)
    private val domains = sites.groupBy { it.app }.entries.sortedByDescending { entry ->
        entry.value.sumOf { it.milliseconds }
    }
    private val webTime = sites.sumOf { it.milliseconds }
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss XXX").withZone(zone)
    private fun time(ms: Long) = clock.format(Instant.ofEpochMilli(ms))

    fun render(format: ReportFormat) = when (format) {
        ReportFormat.JSON -> json()
        ReportFormat.HTML -> html()
        ReportFormat.XLSX -> error("Use ExcelReport.write for binary output")
    }

    // Keep the app-session fields compatible with the existing JSON restore flow.
    private fun json() = JSONObject(Export.json(day)).apply {
        calls?.let { history ->
            put("callLogAvailable",history.available)
            if(history.available) {
                put("callSeconds",history.seconds)
                put("nonExemptSeconds",history.counted)
                put("calls",JSONArray().apply { history.rows.forEach { row ->
                    put(JSONObject().put("at",Instant.ofEpochMilli(row.at).toString()).put("maskedNumber",row.number)
                        .put("direction",row.direction).put("outcome",row.outcome).put("seconds",row.seconds)
                        .put("alwaysAllowed",row.allowed).put("video",row.video).put("wifi",row.wifi))
                } })
            }
        }
        put("timezone", zone.id)
        put("usageAccessAtExport", day.hasAccess)
        put("appMilliseconds", day.total)
        put("appHourlyMilliseconds", JSONArray(hourly))
        put("appSwitches", UsageAnalytics.switches(day.sessions))
        put("blocks", blocks)
        put("completedFocusSessions", focus)
        put("apps", JSONArray().apply {
            day.apps.forEach {
                put(JSONObject().put("package", it.app).put("label", it.label)
                    .put("category", it.category).put("durationMilliseconds", it.milliseconds)
                    .put("visits", it.sessions))
            }
        })
        put("websiteMilliseconds", webTime)
        put("websiteTimeOverlapsApps", true)
        put("websites", JSONArray().apply {
            domains.forEach { (host, rows) ->
                put(JSONObject().put("domain", host).put("visits", rows.size)
                    .put("durationMilliseconds", rows.sumOf { it.milliseconds }))
            }
        })
        put("websiteSessions", JSONArray().apply {
            sites.forEach {
                put(JSONObject().put("domain", it.app)
                    .put("start", Instant.ofEpochMilli(it.start).toString())
                    .put("end", Instant.ofEpochMilli(it.end).toString())
                    .put("durationMilliseconds", it.milliseconds))
            }
        })
    }.toString(2)

    private fun duration(ms: Long): String {
        val s = ms / 1000
        return when {
            s >= 3600 -> "${s / 3600}h ${s / 60 % 60}m ${s % 60}s"
            s >= 60 -> "${s / 60}m ${s % 60}s"
            s > 0 -> "${s}s"
            else -> "${ms}ms"
        }
    }

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun html() = buildString {
        append("""<!doctype html><html lang="en"><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
            <title>TimeLens · ${day.date}</title>
            <style>
            body{font:16px/1.55 system-ui,sans-serif;margin:auto;padding:5%;max-width:840px;background:#f6f7f4;color:#19271e}
            header,section,details{padding:5%;border-radius:22px;background:white;margin-bottom:18px}
            header{background:#182b24;color:white}h1{font-size:clamp(32px,7vw,54px);margin:8px 0;letter-spacing:-.04em}
            h2,summary{font-size:20px;font-weight:650;margin:0}summary{cursor:pointer}
            table{width:100%;border-collapse:collapse;font-size:14px;margin-top:12px}
            th,td{text-align:right;padding:10px 3px;border-bottom:1px solid #e6e9e5;overflow-wrap:anywhere}
            th:first-child,td:first-child{text-align:left;width:45%}small{display:block;opacity:.75}
            .chart{display:flex;align-items:end;gap:1%;height:92px;margin-top:18px}
            .chart i{background:#367859;flex:1;border-radius:4px 4px 0 0;min-height:2px}
            .axis{display:flex;justify-content:space-between;font-size:12px}
            </style><body><header>TimeLens · ${day.date} · ${escape(zone.id)}
            <h1>${duration(day.total)}</h1>App activity · ${day.apps.size} apps · ${day.sessions.size} visits
            <p>${UsageAnalytics.switches(day.sessions)} switches · $blocks blocks · $focus focus sessions completed</p></header>""")
        if (!day.hasAccess) append("<p>Usage access was off at export. Activity may be incomplete.</p>")
        append("<section><h2>Activity by hour</h2><div class=chart>")
        val peak = maxOf(3_600_000L, hourly.max())
        hourly.forEachIndexed { hour, ms ->
            append("""<i title="$hour:00 · ${duration(ms)}" style="height:${ms * 100.0 / peak}%"></i>""")
        }
        append("</div><div class=axis><span>00</span><span>06</span><span>12</span><span>18</span><span>24</span></div></section>")
        fun table(label: String, second: String, third: String) {
            append("<table><tr><th>$label</th><th>$second</th><th>$third</th></tr>")
        }
        append("<section><h2>Apps</h2>")
        table("App", "Visits", "Time")
        day.apps.forEach {
            append("<tr><td>${escape(it.label)}<small>${escape(it.category)} · ${escape(it.app)}</small></td><td>${it.sessions}</td><td>${duration(it.milliseconds)}</td></tr>")
        }
        append("</table></section><section><h2>Websites · ${duration(webTime)}</h2>")
        append("<p>Observed domains only. Website time overlaps browser use and is counted separately.</p>")
        if (sites.isEmpty()) append("<p>No website activity recorded.</p>")
        else {
            table("Domain", "Visits", "Time")
            domains.forEach { (host, rows) ->
                append("<tr><td>${escape(host)}</td><td>${rows.size}</td><td>${duration(rows.sumOf { it.milliseconds })}</td></tr>")
            }
            append("</table>")
        }
        append("</section>")
        val names = day.apps.associate { it.app to it.label }
        fun timeline(label: String, sessions: List<Session>, appNames: Map<String, String>) {
            if (sessions.isEmpty()) return
            append("<details><summary>$label timeline</summary>")
            table(label, "Start", "End")
            sessions.forEach {
                append("<tr><td>${escape(appNames[it.app] ?: it.app)}</td><td>${time(it.start)}</td><td>${time(it.end)}</td></tr>")
            }
            append("</table></details>")
        }
        calls?.let { history ->
            append("<section><h2>Calls · ${history.summary}</h2>")
            if(history.available){
                append("<p>Outside exceptions · ${duration(history.counted*1000)}</p>")
                table("Call","Local time","Duration")
                history.rows.forEach { row ->
                    val tags=listOfNotNull(if(row.allowed)"Allowed" else null,if(row.video)"Video" else null,if(row.wifi)"Wi-Fi" else null)
                    append("<tr><td>${escape(row.number)}<small>${row.direction} · ${row.outcome} ${tags.joinToString(" ")}</small></td><td>${time(row.at)}</td><td>${duration(row.seconds*1000)}</td></tr>")
                }
                append("</table>")
            }
            append("</section>")
        }
        timeline("App", day.sessions, names)
        timeline("Website", sites, emptyMap())
        append("</body></html>")
    }
}
