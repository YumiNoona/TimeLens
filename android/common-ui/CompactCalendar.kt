package `in`.venusapp.timelens.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

@Composable
internal fun CompactCalendar(end: LocalDate, start: LocalDate?, cancel: () -> Unit,
    apply: (LocalDate, LocalDate) -> Unit) {
    val today = LocalDate.now()
    val earliest = today.minusDays(500)
    val range = start != null
    var first by rememberSaveable { mutableStateOf((start ?: end).coerceIn(earliest, today)) }
    var last by rememberSaveable { mutableStateOf(end.coerceIn(earliest, today)) }
    var selectingEnd by rememberSaveable { mutableStateOf(false) }
    var month by rememberSaveable { mutableStateOf((if (range) first else last).withDayOfMonth(1)) }
    val locale = Locale.getDefault()
    val weekday = WeekFields.of(locale).firstDayOfWeek
    val offset = (month.dayOfWeek.value - weekday.value + 7) % 7
    val colors = MaterialTheme.colorScheme
    val label = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    Dialog(onDismissRequest = cancel) {
        Surface(shape = RoundedCornerShape(26.dp), color = colors.surfaceContainer,
            modifier = Modifier.widthIn(max = 380.dp).fillMaxWidth()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (range) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (isEnd in listOf(false, true)) {
                        val day = if (isEnd) last else first
                        val active = selectingEnd == isEnd
                        Surface(onClick = { selectingEnd = isEnd; month = day.withDayOfMonth(1) },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            color = if (active) colors.primaryContainer else colors.surfaceContainerHigh) {
                            Column(Modifier.padding(10.dp)) {
                                Text(if (isEnd) "End" else "Start", style = MaterialTheme.typography.labelSmall)
                                Text(day.format(label), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ month = month.minusMonths(1) }, enabled = month > earliest) {
                        Icon(Icons.Outlined.ChevronLeft, "Previous month")
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)),
                            style = MaterialTheme.typography.titleSmall)
                    }
                    IconButton({ month = month.plusMonths(1) }, enabled = month.plusMonths(1) <= today) {
                        Icon(Icons.Outlined.ChevronRight, "Next month")
                    }
                }
                Row {
                    repeat(7) { index ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(weekday.plus(index.toLong()).getDisplayName(TextStyle.SHORT, locale),
                                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
                Column {
                    repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
                        Row {
                            repeat(7) { col ->
                                val number = week * 7 + col - offset + 1
                                if (number !in 1..month.lengthOfMonth()) {
                                    Spacer(Modifier.weight(1f))
                                } else {
                                    val date = month.withDayOfMonth(number)
                                    val enabled = date in earliest..today && (!selectingEnd || date >= first)
                                    val edge = date == last || date == first
                                    val inside = range && date in first..last
                                    Surface(onClick = {
                                        if (!range) { first = date; last = date }
                                        else if (selectingEnd) last = date
                                        else {
                                            first = date
                                            last = maxOf(first, last)
                                            selectingEnd = true
                                        }
                                    }, enabled = enabled,
                                        modifier = Modifier.weight(1f).height(40.dp).padding(1.dp).semantics {
                                            contentDescription = date.format(label)
                                            selected = edge
                                        },
                                        shape = RoundedCornerShape(if (edge) 14.dp else 6.dp),
                                        border = if (date == today && !edge) BorderStroke(1.dp, colors.outline) else null,
                                        color = when { edge -> colors.primary; inside -> colors.secondaryContainer; else -> Color.Transparent },
                                        contentColor = when {
                                            edge -> colors.onPrimary
                                            !enabled -> colors.onSurface.copy(alpha = .3f)
                                            inside -> colors.onSecondaryContainer
                                            else -> colors.onSurface
                                        }) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(number.toString(), style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (range) Text("${last.toEpochDay() - first.toEpochDay() + 1} d",
                        style = MaterialTheme.typography.labelMedium)
                    else TextButton({ apply(today, today) }) { Text("Today") }
                    Spacer(Modifier.weight(1f))
                    TextButton(cancel) { Text("Cancel") }
                    Button({ apply(first, last) }) { Text("Apply") }
                }
            }
        }
    }
}
