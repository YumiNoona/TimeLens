package family

import kotlin.math.*

data class Position(val at: Long, val lat: Double, val lon: Double, val accuracy: Int) {
    fun distance(other: Position): Double {
        val x = Math.toRadians(other.lon - lon)
        val y = Math.toRadians(other.lat - lat)
        val h = sin(y/2).pow(2) + cos(Math.toRadians(lat))*cos(Math.toRadians(other.lat))*sin(x/2).pow(2)
        return 12742000 * asin(sqrt(h.coerceIn(0.0,1.0)))
    }
    fun valid(now: Long) = lat in -90.0..90.0 && lon in -180.0..180.0 &&
        accuracy in 0..200 && at in now-90_000..now+60_000
    fun sampleAfter(last: Position?) = last == null || at-last.at >= 600_000 ||
        (at-last.at >= 30_000 && distance(last) >= max(50,accuracy+last.accuracy))
}

/** A new place starts with a baseline, never a fabricated arrival.
 * Two distinct reliable fixes across the boundary confirm each transition. */
data class Boundary(val inside: Boolean?=null, val last: Long=0, val candidate: Long=0) {
    fun observe(point: Position, center: Position, radius: Int, now: Long): Boundary {
        if (!point.valid(now) || point.at <= last || point.accuracy > radius/2) return this
        val distance = point.distance(center)
        val margin = max(15,point.accuracy)
        val next = when {
            distance < radius-margin -> true
            distance > radius+margin -> false
            else -> return copy(last=point.at,candidate=0)
        }
        if (inside == null || next == inside) return Boundary(next,point.at)
        if (candidate == 0L || point.at-candidate > 120_000) return copy(last=point.at,candidate=point.at)
        if (point.at-candidate < 8000) return copy(last=point.at)
        return Boundary(next,point.at)
    }
}
