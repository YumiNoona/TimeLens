package `in`.venusapp.timelens.platform

import android.content.Context
import android.net.Uri
import android.telecom.*
import android.telephony.TelephonyManager
import java.time.LocalDate
import kotlinx.coroutines.*
import `in`.venusapp.timelens.data.*

private fun Context.blockNewCall(handle:Uri?):Boolean {
    val cfg=CallSettings(this)
    if(!cfg.enabled || handle?.scheme!="tel" || getSystemService(TelecomManager::class.java).defaultDialerPackage==packageName)return false
    val raw=handle.schemeSpecificPart.orEmpty().substringBefore(',').substringBefore(';')
    val number=cfg.normalize(raw) ?: return false
    val policy=cfg.policy
    if(number in policy.exceptions || getSystemService(TelephonyManager::class.java).isEmergencyNumber(raw))return false
    // An unavailable usage provider must not invalidate a call limit already reached.
    val history = callHistory(LocalDate.now())
    if (history.available && policy.deny(number, history.counted * 1000L, false, false)) return true
    return policy.followPhone && phoneAllowance(this)?.let { !it.paused && it.left == 0L } == true
}

// Telecom has a five-second response deadline. Keep blocking I/O off the callback thread.
private fun Context.checkNumber(handle:Uri?,respond:(Boolean)->Unit){
    val app=applicationContext
    val work=CoroutineScope(Dispatchers.IO).async {runCatching { app.blockNewCall(handle) }.getOrDefault(false)}
    CoroutineScope(Dispatchers.Main.immediate).launch {
        val deny=withTimeoutOrNull(3000){work.await()} ?: false
        work.cancel()
        respond(deny)
    }
}

class IncomingFilter:CallScreeningService(){
    override fun onScreenCall(details:Call.Details){
        if(details.callDirection!=Call.Details.DIRECTION_INCOMING)return
        val emergency=details.hasProperty(Call.Details.PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL) ||
            details.hasProperty(Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE)
        checkNumber(if(emergency)null else details.handle){deny->
            respondToCall(details,CallResponse.Builder().setDisallowCall(deny).setRejectCall(deny).build())
        }
    }
}

class OutgoingFilter:CallRedirectionService(){
    override fun onPlaceCall(handle:Uri,initialPhoneAccount:PhoneAccountHandle,allowInteractiveResponse:Boolean){
        checkNumber(handle){deny-> if(deny)cancelCall() else placeCallUnmodified() }
    }
}
