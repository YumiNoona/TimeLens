package `in`.venusapp.timelens.domain

data class CallPolicy(val minutes:Int=60, val exceptions:Set<String> = emptySet(), val followPhone:Boolean=true) {
    fun deny(number:String?, usedMs:Long, phoneSpent:Boolean, emergency:Boolean):Boolean {
        if(emergency || (number!=null && number in exceptions)) return false
        return usedMs >= minutes * 60000L || (followPhone && phoneSpent)
    }
}
