package `in`.venusapp.timelens.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun HistoryScreen(
    state: UiState,
    model: AppModel,
    modifier: Modifier = Modifier,
    onDate: (LocalDate) -> Unit = { model.refresh(it) },
    onAccess: () -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var showTaps by rememberSaveable { mutableStateOf(false) }
    val range = state.historyRange
    val end = if (range == 365 || range == 500) LocalDate.now() else state.date
    val report = state.report?.takeIf { it.end == end && it.days == range }
    val apps = report?.apps.orEmpty()
    val timelineOptions = rememberTimelineOptions()
    val timeline = rememberTimelineContent(state, timelineOptions)
    var periodAppsExpanded by rememberSaveable { mutableStateOf(false) }
    var visibleApps by rememberSaveable { mutableIntStateOf(8) }
    val web =
        remember(state.webHistory, state.date) {
            val from = state.date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val until =
                state.date
                    .plusDays(1)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            state.webHistory
                .filter { it.end > from && it.start < until }
                .groupBy { it.app }
                .map { entry ->
                    entry.key to
                        entry.value.sumOf {
                            (minOf(it.end, until) - maxOf(it.start, from)).coerceAtLeast(0)
                        }
                }
                .sortedByDescending { it.second }
        }
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(if (LocalDisplay.current.compact) 14.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "history-date") { DateSelector(state.date, onDate) }
        item(key = "history-loading") {
            Box(Modifier.fillMaxWidth().height(4.dp)) {
                if (state.reportLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (state.day?.hasAccess == false) item(key = "history-access") { PermissionCard(onAccess) }
        state.error?.let { message ->
            item(key = "history-error") { InfoCard("Could not refresh", message) }
        }
        item(key = "history-controls") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SectionTitle("Your history.", "Trends across days, plus every visit in order.")
                if (range == 365)
                    Text(
                        "Last year · choose any saved day to inspect its visits below.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                HistoryRangeSelector(range, model::setHistoryRange)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(range == 1, { model.setHistoryRange(1) }, { Text("Day") })
                    TextButton(onClick = {
                        val date = state.date
                        val start = maxOf(date.minusDays(range - 1L), LocalDate.now().minusDays(500))
                        android.app.DatePickerDialog(context, { _, y, m, d ->
                            model.setHistoryRange((date.toEpochDay() - LocalDate.of(y, m + 1, d).toEpochDay()).toInt() + 1)
                        }, start.year, start.monthValue - 1, start.dayOfMonth).apply {
                            setTitle("Start date · ends $date")
                            datePicker.minDate = LocalDate.now().minusDays(500).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                            datePicker.maxDate = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        }.show()
                    }) { Text("Custom start") }
                    Text("$range d", style = MaterialTheme.typography.labelMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = {
                        val weekEnd = minOf(state.date.plusDays(7L - state.date.dayOfWeek.value), LocalDate.now())
                        model.setHistoryRange(weekEnd.dayOfWeek.value)
                        onDate(weekEnd)
                    }) { Text("Calendar week") }
                    TextButton(onClick = {
                        val monthEnd = minOf(state.date.withDayOfMonth(state.date.lengthOfMonth()), LocalDate.now())
                        model.setHistoryRange(monthEnd.dayOfMonth)
                        onDate(monthEnd)
                    }) { Text("Calendar month") }
                }
                Text("${end.minusDays(range - 1L)}  –  $end", style = MaterialTheme.typography.titleSmall)
                Row(
                    Modifier.height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Metric(
                        "Total time",
                        report?.let { usage(it.total) } ?: "…",
                        "${apps.size} apps",
                        Modifier.weight(1f),
                    )
                    Metric(
                        "Daily average",
                        report?.let { usage(it.total / range) } ?: "…",
                        "Saved activity",
                        Modifier.weight(1f),
                    )
                }
                if (report != null) {
                    val prior = report.previous.values.sum()
                    val change = report.total - prior
                    val first = end.minusDays(2L * range - 1)
                    val available = first >= LocalDate.now().minusDays(model.preferences.retention - 1L) && prior > 0
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("${apps.sumOf { it.sessions }} visits · ${report.tapCounts.values.sum()} recorded taps",
                                style = MaterialTheme.typography.titleSmall)
                            if (available) {
                                Text(if (change == 0L) "Same screen time" else
                                    usage(kotlin.math.abs(change)) + if (change > 0) " more" else " less",
                                    style = MaterialTheme.typography.headlineSmall)
                                Text("Previous · $first – ${end.minusDays(range.toLong())}\n${usage(prior)} · ${report.previousVisits} visits")
                            } else Text("No comparable period saved")
                            Text("Based on saved sessions. Today and days with gaps may be incomplete.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (model.preferences.retention < range) {
                    InfoCard(
                        "Shorter retention is enabled",
                        "Only the last ${model.preferences.retention} days are retained. Deleted history cannot be recovered.",
                    )
                    TextButton(onClick = { model.edit { it.preferences.retention = 501 } }) {
                        Text("Keep 500 days plus today")
                    }
                }
            }
        }
        item(key = "week-chart") { WeekChart(state, onDate) }
        item(key = "category-chart") { CategoryChart(apps) }
        if (apps.isNotEmpty())
            item(key = "period-app-title") {
                OutlinedCard(
                    onClick = { periodAppsExpanded = !periodAppsExpanded },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Outlined.Apps, null)
                        Column(Modifier.weight(1f)) {
                            Text("Period app totals", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "$range days · " + apps.size + " apps",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Icon(
                            if (periodAppsExpanded) Icons.Outlined.ExpandLess
                            else Icons.Outlined.ExpandMore,
                            if (periodAppsExpanded) "Collapse period app totals"
                            else "Expand period app totals",
                        )
                    }
                }
            }
        if (periodAppsExpanded) {
            items(
                apps.take(visibleApps),
                key = { "period:${it.app}" },
                contentType = { "period-app" },
            ) { app ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AppIcon(app.app, app.label)
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontWeight = FontWeight.Medium)
                            val prior = report?.previous?.get(app.app)
                            Text("Longest " + usage(report?.longest?.get(app.app) ?: 0L) +
                                " · ${report?.tapCounts?.get(app.app) ?: 0} taps",
                                style = MaterialTheme.typography.bodySmall)
                            if (prior != null) Text("Previously " + usage(prior), style = MaterialTheme.typography.bodySmall)
                            Text(
                                "${app.sessions} visits · ${app.category}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(usage(app.milliseconds))
                    }
                }
            }
            if (apps.size > visibleApps)
                item(key = "more-period-apps") {
                    TextButton(onClick = { visibleApps += 20 }) {
                        Text("Show more apps in this period")
                    }
                }
        }
        val taps = state.day?.taps.orEmpty()
        if (taps.isNotEmpty()) {
            item(key = "tap-summary") {
                OutlinedButton({ showTaps = !showTaps }, Modifier.fillMaxWidth()) {
                    Text((if (showTaps) "Hide" else "Show") + " ${taps.size} taps · ${state.date}")
                }
            }
            if (showTaps) {
                val labels = state.installed.associate { it.app to it.label }
                val formatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
                items(taps, contentType = { "tap" }) { tap ->
                    Row {
                        Text(labels[tap.app] ?: tap.app, Modifier.weight(1f))
                        Text(formatter.format(java.time.Instant.ofEpochMilli(tap.at)))
                    }
                }
            }
        }
        timelineItems(timeline, timelineOptions)
        item(key = "website-title") {
            SectionTitle(
                "Website history",
                "Observed domains on the selected day · included in browser app time",
            )
        }
        if (web.isEmpty())
            item(key = "website-empty") {
                InfoCard(
                    "No website observations",
                    "Enable website tracking in Block.",
                )
            }
        items(web, key = { "website:${it.first}" }, contentType = { "website-row" }) { (host, ms) ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(Icons.Outlined.Language, null)
                    Text(host, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    Text(usage(ms))
                }
            }
        }
    }
}
