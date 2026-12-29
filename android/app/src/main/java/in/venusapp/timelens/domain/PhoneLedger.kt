package `in`.venusapp.timelens.domain

/** Screen time is continuous across app changes. Empty package means unlocked system UI. */
internal object PhoneLedger {
    fun build(events: List<Observation>, from: Long, until: Long): List<Session> {
        if (from >= until) return emptyList()
        val rows = mutableListOf<Session>()
        var awake: Boolean? = null
        var locked = false
        var app = ""
        var activity = ""
        var cursor = from
        fun advance(at: Long) {
            if (at <= cursor) return
            if (awake == true && !locked) {
                val last = rows.lastOrNull()
                if (last?.app == app && last.end == cursor) rows[rows.lastIndex] = last.copy(end = at)
                else rows.add(Session(app, cursor, at))
            }
            cursor = at
        }
        for (e in events.sortedBy { it.at }) {
            if (e.at > until) break
            advance(e.at)
            when (e.kind) {
                Observation.Kind.SCREEN_ON -> awake = true
                Observation.Kind.UNLOCK -> { awake = true; locked = false }
                Observation.Kind.SCREEN_OFF -> awake = false
                Observation.Kind.LOCK -> locked = true
                Observation.Kind.RESUME -> {
                    if (awake == null) awake = true
                    app = e.app
                    activity = e.activity
                }
                Observation.Kind.PAUSE -> if (app == e.app && (e.activity.isEmpty() || activity == e.activity)) {
                    app = ""
                    activity = ""
                }
                Observation.Kind.SHUTDOWN, Observation.Kind.STARTUP -> {
                    app = ""
                    activity = ""
                    awake = if (e.kind == Observation.Kind.STARTUP) null else false
                    locked = false
                }
            }
        }
        advance(until)
        return rows
    }
}
