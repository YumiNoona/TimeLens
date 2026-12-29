package `in`.venusapp.timelens.domain

import java.time.ZonedDateTime
import java.util.UUID

enum class Strength { Normal, Medium, Strict }

data class SharedBudget(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val phone: Boolean = true,
    val packages: Set<String> = emptySet(),
    val minutes: Int = 120,
    val days: Set<Int> = (1..7).toSet(),
    val start: Int = 0,
    val end: Int = 1440,
    val strength: Strength = Strength.Strict,
    val enabled: Boolean = true,
    val breakUntil: Long = 0,
    val continueAfterPhone: Boolean = false,
    val alertMinutes: Set<Int> = emptySet(),
    val vibrate: Boolean = false,
    val countPlayback: Boolean = false,
) {
    fun nextAlert(previousMs: Long, remainingMs: Long): Int? =
        alertMinutes.filter { it in 1 until minutes && remainingMs > 0 &&
            remainingMs <= it * 60000L && previousMs > it * 60000L }.minOrNull()

    fun includes(app: String) = (app in packages) != phone

    // A scheduled allowance counts only usage within the selected local hours.
    fun window(now: ZonedDateTime): LongRange? {
        if (!enabled || now.dayOfWeek.value !in days) return null
        val date = now.toLocalDate()
        fun boundary(minute: Int) = date.atStartOfDay().plusMinutes(minute.toLong())
            .atZone(now.zone).toInstant().toEpochMilli()
        return (boundary(start) until boundary(end)).takeIf { now.toInstant().toEpochMilli() in it }
    }

    fun used(rows: List<Session>, window: LongRange): Long = rows.sumOf {
        if (includes(it.app)) (minOf(window.last + 1, it.end) - maxOf(window.first, it.start)).coerceAtLeast(0)
        else 0L
    }

    // A group spends at most one second per second, even during split-screen
    // playback or when a video is simultaneously visible and playing.
    fun total(visible: List<Session>, playback: List<Session>, window: LongRange): Long {
        if (phone || !countPlayback || playback.isEmpty()) return used(visible, window)
        var cursor = window.first
        var total = 0L
        for (row in (visible + playback).filter { includes(it.app) }.sortedBy { it.start }) {
            val end = minOf(window.last + 1, row.end)
            total += (end - maxOf(cursor, row.start)).coerceAtLeast(0)
            cursor = maxOf(cursor, end)
        }
        return total
    }

    companion object {
        // Input contains only the rules active for this app. Group caps always apply.
        fun blockingRule(decisions: Map<SharedBudget, BlockDecision>, measured: Map<String, Long>): SharedBudget? {
            val denied = decisions.filterValues { it.blocked }.keys
            denied.filterNot { it.phone }.maxByOrNull { it.strength }?.let { return it }
            val extend = decisions.keys.any {
                !it.phone && it.continueAfterPhone && (measured[it.id] ?: Long.MAX_VALUE) < it.minutes * 60000L
            }
            return denied.filter { !extend || measured[it.id] == null }.maxByOrNull { it.strength }
        }
    }

    fun decision(used: Long?, now: Long): BlockDecision {
        if (strength != Strength.Strict && breakUntil > now)
            return BlockDecision(false, reevaluateInMs = breakUntil - now)
        if (used == null) return BlockDecision(true, "Enable Usage access to check $name")
        val left = minutes * 60_000L - used
        return BlockDecision(left <= 0, "$name · $minutes min used", if (left > 0) left else 60_000)
    }
}
