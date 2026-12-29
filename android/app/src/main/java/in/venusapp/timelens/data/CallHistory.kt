package `in`.venusapp.timelens.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog.Calls
import java.time.LocalDate
import java.time.ZoneId

internal data class LoggedCall(val at:Long, val number:String, val direction:String, val outcome:String,
    val seconds:Long, val allowed:Boolean, val video:Boolean, val wifi:Boolean)

internal data class CallHistory(val rows:List<LoggedCall>,val available:Boolean=true) {
    val seconds get()=rows.sumOf { it.seconds }
    val counted get()=rows.sumOf { if(it.allowed) 0L else it.seconds }
    val summary get()=if(!available) "Call log unavailable" else "${rows.size} calls · ${seconds/60}m ${seconds%60}s"
}

internal fun Context.canReadCalls()=checkSelfPermission(Manifest.permission.READ_CALL_LOG)==PackageManager.PERMISSION_GRANTED

// Use the local day of the log entry. Android reports duration in whole seconds after hang-up.
internal fun Context.callHistory(date:LocalDate,zone:ZoneId=ZoneId.systemDefault()):CallHistory {
    val unavailable=CallHistory(emptyList(),false)
    if(!canReadCalls())return unavailable
    val cfg=CallSettings(this)
    val exceptions=cfg.policy.exceptions
    val from=date.atStartOfDay(zone).toInstant().toEpochMilli()
    val to=date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return runCatching {
        val rows=mutableListOf<LoggedCall>()
        contentResolver.query(Calls.CONTENT_URI,arrayOf(Calls.DATE,Calls.NUMBER,Calls.TYPE,Calls.DURATION,Calls.FEATURES,Calls.NUMBER_PRESENTATION),
            "date >= ? AND date < ?",arrayOf(from.toString(),to.toString()),"date ASC")?.use { cursor ->
            while(cursor.moveToNext()){
                val type=cursor.getInt(2)
                val seconds=cursor.getLong(3).coerceAtLeast(0)
                val outcome=when(type){
                    Calls.INCOMING_TYPE -> "Answered"
                    Calls.OUTGOING_TYPE -> if(seconds>0)"Connected" else "No recorded time"
                    Calls.MISSED_TYPE -> "Missed"
                    Calls.REJECTED_TYPE -> "Declined"
                    Calls.BLOCKED_TYPE -> "Blocked"
                    Calls.ANSWERED_EXTERNALLY_TYPE -> "Answered elsewhere"
                    else -> continue
                }
                val number=if(cursor.getInt(5)==Calls.PRESENTATION_ALLOWED)cfg.normalize(cursor.getString(1).orEmpty()) else null
                val flags=cursor.getInt(4)
                rows+=LoggedCall(cursor.getLong(0),number?.let{"••••"+it.takeLast(4)} ?: "Private / unknown",
                    if(type==Calls.OUTGOING_TYPE)"Outgoing" else "Incoming",outcome,
                    if(type==Calls.INCOMING_TYPE || type==Calls.OUTGOING_TYPE)seconds else 0,
                    number!=null && number in exceptions,flags and Calls.FEATURES_VIDEO!=0,flags and Calls.FEATURES_WIFI!=0)
            }
        } ?: return unavailable
        CallHistory(rows)
    }.getOrDefault(unavailable)
}
