package `in`.venusapp.timelens.domain

import java.time.ZonedDateTime

/** Only locally selected apps are eligible. An unavailable usage ledger fails open. */
object ManagedLimits {
    fun targets(
        selected: Set<String>, safe: Set<String>, rules: List<SharedBudget>,
        usage: Map<String, Long>, at: ZonedDateTime,
    ): Set<String> {
        val active = rules.filter { it.window(at) != null && it.id in usage }
        return (selected - safe).filterTo(mutableSetOf()) { app ->
            val decisions = active.filter { it.includes(app) }.associateWith {
                it.decision(usage[it.id], at.toInstant().toEpochMilli())
            }
            SharedBudget.blockingRule(decisions, usage) != null
        }
    }
}
