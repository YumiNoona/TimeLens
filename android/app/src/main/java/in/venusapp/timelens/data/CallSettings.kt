package `in`.venusapp.timelens.data

import androidx.core.content.edit

import android.content.Context
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.time.LocalDate
import java.util.Locale
import `in`.venusapp.timelens.domain.networkNumber
import `in`.venusapp.timelens.domain.CallPolicy

internal class CallSettings(private val c:Context) {
    val store=c.getSharedPreferences("call_allowance",0)
    val enabled get()=store.getBoolean("enabled",false)
    val policy get()=CallPolicy(store.getInt("minutes",60),store.getStringSet("numbers",emptySet()).orEmpty().toSet(),store.getBoolean("follow",true))
    fun save(on:Boolean,p:CallPolicy){
        store.edit { putBoolean("enabled",on).putInt("minutes",p.minutes)
            .putStringSet("numbers",p.exceptions.toSet()).putBoolean("follow",p.followPhone) }
    }
    fun normalize(raw:String):String? {
        val value=networkNumber(raw) ?: return null
        val region=runCatching { c.getSystemService(TelephonyManager::class.java).simCountryIso }.getOrNull()
            .orEmpty().ifBlank { Locale.getDefault().country }.uppercase(Locale.US)
        return PhoneNumberUtils.formatNumberToE164(value,region) ?: value
    }
    fun used(date:LocalDate=LocalDate.now())=if(store.getString("day","")==date.toString())store.getLong("used",0L) else 0L
    fun add(delta:Long) {
        val now=java.time.ZonedDateTime.now()
        val date=now.toLocalDate()
        val sinceMidnight=java.time.Duration.between(date.atStartOfDay(now.zone),now).toMillis()
        store.edit { putString("day",date.toString()).putLong("used",used(date)+delta.coerceIn(0,sinceMidnight)) }
    }
}
