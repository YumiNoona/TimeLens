package `in`.venusapp.timelens.data

import androidx.test.platform.app.InstrumentationRegistry
import `in`.venusapp.timelens.domain.Session
import `in`.venusapp.timelens.domain.SharedBudget
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Test

class ExcelReportTest {
    @Test fun workbookIncludesAllSheetsAndNeverInterpretsLabelsAsFormulas() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val zone = ZoneId.of("Asia/Kolkata")
        val date = LocalDate.of(2026,12,28)
        val start = date.atTime(8,0).atZone(zone).toInstant().toEpochMilli()
        val app = "demo.editor"
        val day = DayUsage(date,listOf(Session(app,start,start+90000)),
            listOf(AppUsage(app,"=A1 & <Editor>",90000,1,"Work",0)),true,listOf(Tap(start + 1000,app)))
        val report = DailyReport(day,listOf(Session("example.org",start,start+5000)),1,0,zone,
            listOf(Signal(start,start+30000,app,5),Signal(start+30000,start+90000,app,6)),
            listOf(BlockEvent(app,start+90000,"Limit reached")), CallHistory(listOf(
                LoggedCall(start,"••••0123","Incoming","Answered",123,true,false,true),
                LoggedCall(start,"••••0456","Outgoing","Connected",34,false,true,false))))
        assertTrue(report.render(ReportFormat.JSON).contains("\"nonExemptSeconds\": 34"))
        assertTrue(report.render(ReportFormat.HTML).contains("••••0123"))
        val file = context.cacheDir.resolve("fixture.xlsx")
        file.outputStream().use { ExcelReport.write(report,it) }
        ZipFile(file).use { zip ->
            assertEquals(9,zip.entries().asSequence().count { it.name.startsWith("xl/worksheets/") })
            val calls = zip.getInputStream(zip.getEntry("xl/worksheets/s9.xml")).bufferedReader().readText()
            assertTrue(calls.contains("••••0456") && calls.contains("<v>123</v>"))
            val apps = zip.getInputStream(zip.getEntry("xl/worksheets/s2.xml")).bufferedReader().readText()
            assertTrue(apps.contains("=A1 &amp; &lt;Editor&gt;"))
            assertFalse(apps.contains("<f>"))
            assertTrue(apps.contains("<v>30.0</v>"))
            assertTrue(apps.contains("<v>60.0</v>"))
        }
    }

    @Test fun exampleWorkbookUsesLocalTime() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val zone = ZoneId.of("Asia/Kolkata")
        val date = LocalDate.of(2026,12,28)
        val start = date.atTime(8,0).atZone(zone).toInstant().toEpochMilli()
        val end = start + 120 * 60000
        val notes = "demo.notes"
        val browser = "demo.browser"
        val day = DayUsage(date,listOf(Session(notes,start,start+1200000),Session(browser,start+1200000,end)),
            listOf(AppUsage(browser,"Browser",6000000,1,"Web",0),AppUsage(notes,"Notes",1200000,1,"Work",0)),
            true,listOf(Tap(start+1201000,browser),Tap(start+4000,notes)))
        val report = DailyReport(day,listOf(Session("example.org",start+1200000,start+1290000)),1,0,zone,
            listOf(Signal(start,start+180000,notes,5),Signal(start+180000,start+1200000,notes,4),
                Signal(start+1200000,start+1260000,browser,4),Signal(start+1260000,end,browser,6)),
            listOf(BlockEvent(browser,end,"Whole phone · 120 min used")))
        context.cacheDir.resolve("sample.xlsx").outputStream().use { ExcelReport.write(report,it) }
    }

    @Test fun exhaustedLimitSurvivesMeasurementGapsAndResetsTomorrow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rule = SharedBudget()
        assertFalse(Preferences(context).reached(rule,100,7199999))
        assertTrue(Preferences(context).reached(rule,100,7200000))
        assertTrue(Preferences(context).reached(rule,100,null))
        assertTrue(Preferences(context).reached(rule,100,0))
        assertFalse(Preferences(context).reached(rule,200,0))
    }
}
