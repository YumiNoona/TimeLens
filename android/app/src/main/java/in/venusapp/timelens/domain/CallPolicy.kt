package `in`.venusapp.timelens.domain

data class CallPolicy(val minutes:Int=60, val exceptions:Set<String> = emptySet(), val followPhone:Boolean=true) {
    fun deny(number:String?, usedMs:Long, phoneSpent:Boolean, emergency:Boolean):Boolean {
        if(emergency || (number!=null && number in exceptions)) return false
        return usedMs >= minutes * 60000L || (followPhone && phoneSpent)
    }
}

// Post-dial digits control an extension, not the number Android connected to.
internal fun networkNumber(raw: String): String? {
    val digits = raw.substringBefore(',').substringBefore(';').trim().replace(Regex("[ ().-]"), "")
    return digits.takeIf { Regex("[+]?\\d{5,15}").matches(it) }
}
