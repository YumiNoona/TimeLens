package `in`.venusapp.timelens.data

import `in`.venusapp.timelens.domain.UsageAnalytics
import java.io.OutputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Streaming OOXML with inline strings. App labels never become spreadsheet formulas. */
internal object ExcelReport {
    const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    private val sheets = listOf("Overview", "Apps", "Visits", "Hourly", "Keyboard and idle", "Clicks", "Websites", "Blocks", "Calls")
    private const val main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    fun write(report: DailyReport, output: OutputStream) = ZipOutputStream(output.buffered()).use { zip ->
        fun xml(value: String) = zip.write(value.toByteArray())
        fun entry(name: String, body: String) {
            zip.putNextEntry(ZipEntry(name))
            xml(body)
            zip.closeEntry()
        }
        fun links(body: String) = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$body</Relationships>"""
        fun parts(body: (Int) -> String) = (1..sheets.size).joinToString("") { body(it) }
        entry("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
            <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
            <Default Extension="xml" ContentType="application/xml"/>
            <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
            <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
            parts { """<Override PartName="/xl/worksheets/s$it.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } + "</Types>")
        entry("_rels/.rels", links("""<Relationship Id="rId1" Type="$rel/officeDocument" Target="xl/workbook.xml"/>"""))
        entry("xl/workbook.xml", """<workbook xmlns="$main" xmlns:r="$rel"><sheets>""" +
            parts { """<sheet name="${sheets[it-1]}" sheetId="$it" r:id="rId$it"/>""" } + "</sheets></workbook>")
        entry("xl/_rels/workbook.xml.rels", links(parts { """<Relationship Id="rId$it" Type="$rel/worksheet" Target="worksheets/s$it.xml"/>""" } +
            """<Relationship Id="styles" Type="$rel/styles" Target="styles.xml"/>"""))
        entry("xl/styles.xml", """<styleSheet xmlns="$main">
            <fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="Calibri"/></font></fonts>
            <fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF154D50"/><bgColor indexed="64"/></patternFill></fill></fills>
            <borders count="1"><border/></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
            <cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFill="1" applyFont="1"/></cellXfs>
            <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
        var sheet = 0
        var row = 0
        var columns = 0
        fun cells(vararg values: Any) {
            row++
            xml(if (row == 1) """<row r="1" ht="24" customHeight="1">""" else """<row r="$row">""")
            values.forEachIndexed { i, v ->
                val ref = ('A' + i).toString() + row
                if (v is Number) xml("""<c r="$ref"><v>$v</v></c>""")
                else {
                    val escaped = v.toString().filter { it >= ' ' && it != '\uFFFF' && it != '\uFFFE' }.take(32767)
                        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    xml("""<c r="$ref" t="inlineStr" s="${if (row == 1) 1 else 0}"><is><t>$escaped</t></is></c>""")
                }
            }
            xml("</row>")
        }
        fun finish() {
            xml("""</sheetData><autoFilter ref="A1:${'A' + (columns - 1)}$row"/></worksheet>""")
            zip.closeEntry()
        }
        fun start(vararg titles: String) {
            if (sheet > 0) finish()
            row = 0
            columns = titles.size
            zip.putNextEntry(ZipEntry("xl/worksheets/s${++sheet}.xml"))
            xml("""<worksheet xmlns="$main"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>""")
            titles.indices.forEach { i ->
                val width = when { sheet == 1 && i == 1 -> 88; i < 2 -> 35; titles[i] == "Reason" -> 55; else -> 21 }
                xml("""<col min="${i+1}" max="${i+1}" width="$width" customWidth="1"/>""")
            }
            xml("</cols><sheetData>")
            cells(*titles)
        }
        val day = report.day
        val clock = DateTimeFormatter.ofPattern("HH:mm:ss.SSS XXX").withZone(report.zone)
        fun time(ms: Long) = clock.format(Instant.ofEpochMilli(ms))
        val labels = day.apps.associate { it.app to it.label }
        val clicks = day.taps.groupingBy { it.app }.eachCount()
        val samples = report.signals.groupBy { it.app }
        fun List<Signal>.seconds(filter: (Signal) -> Boolean) =
            if (isEmpty()) "Unknown" else sumOf { if (filter(it)) it.end - it.start else 0L } / 1000.0
        start("TimeLens · ${day.date}", "Value")
        cells("Time zone", report.zone.id)
        cells("Usage access at export", day.hasAccess.toString())
        cells("Foreground seconds", day.total / 1000.0)
        cells("App visits", day.sessions.size)
        cells("App switches", UsageAnalytics.switches(day.sessions))
        cells("Recorded clicks", day.taps.size)
        cells("Observed seconds", report.signals.seconds { true })
        cells("Keyboard visible seconds", report.signals.seconds { it.keyboard })
        cells("Estimated idle seconds", report.signals.seconds { it.idle })
        cells("Blocking off while observed (s)", report.signals.seconds { !it.blocking })
        cells("Blocks", report.blocks)
        cells("Completed focus sessions", report.focus)
        val log = report.calls
        cells("Calls",log?.summary ?: "Call reporting off")
        if(log!=null && log.available){
            cells("Talk time (s)",log.seconds)
            cells("Outside exceptions (s)",log.counted)
            cells("Longest call (s)",log.rows.maxOfOrNull { it.seconds } ?: 0)
            for(direction in listOf("Incoming","Outgoing")){
                val rows=log.rows.filter { it.direction==direction }
                cells("$direction calls",rows.size)
                cells("$direction seconds",rows.sumOf { it.seconds })
            }
            for(status in listOf("Missed","Declined","Blocked"))cells("$status calls",log.rows.count {it.outcome==status})
        }
        cells("Coverage", "Missing observations are unknown. Only tracked foreground sessions count.")
        cells("Idle estimate", "60s without a reported click, scroll or app change. Reading and video can look idle.")
        cells("Keyboard", "Window visible at sampling time. No keys or text collected. Times overlap app use.")
        cells("Websites", "Domain time overlaps browser time. Clicks are Android-reported events only.")
        start("App","Package","Category","Seconds","Visits","Clicks","Observed (s)","Keyboard (s)","Est. idle (s)")
        day.apps.forEach {
            val spans = samples[it.app].orEmpty()
            cells(it.label,it.app,it.category,it.milliseconds/1000.0,it.sessions,clicks[it.app] ?: 0,
                spans.seconds { true },spans.seconds { s -> s.keyboard },spans.seconds { s -> s.idle })
        }
        start("App","Package","From","To","Seconds")
        day.sessions.forEach { cells(labels[it.app] ?: it.app,it.app,time(it.start),time(it.end),it.milliseconds/1000.0) }
        start("Local hour","Foreground seconds")
        UsageAnalytics.hourly(day.sessions, day.date, report.zone).forEachIndexed { hour, ms -> cells(hour,ms/1000.0) }
        start("App","Package","From","To","Seconds","Keyboard visible","Estimated idle","Blocking on")
        report.signals.forEach { cells(labels[it.app] ?: it.app,it.app,time(it.start),time(it.end),(it.end-it.start)/1000.0,
            it.keyboard.toString(),it.idle.toString(),it.blocking.toString()) }
        start("App","Package","At")
        day.taps.asReversed().forEach { cells(labels[it.app] ?: it.app,it.app,time(it.at)) }
        start("Domain","From","To","Seconds")
        report.sites.forEach { cells(it.app,time(it.start),time(it.end),it.milliseconds/1000.0) }
        start("App or site","At","Reason")
        report.events.forEach { cells(it.app,time(it.at),it.reason) }
        start("Local time","Number (last 4)","Direction","Result","Talk time (s)","Always allowed","Video","Wi-Fi")
        if(log==null || !log.available)cells(log?.summary ?: "Call reporting off")
        else log.rows.forEach { cells(time(it.at),it.number,it.direction,it.outcome,it.seconds,
            it.allowed.toString(),it.video.toString(),it.wifi.toString()) }
        finish()
    }
}
