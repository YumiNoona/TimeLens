@file:Suppress("DEPRECATION")
package `in`.venusapp.timelens.platform

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.*
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.venusapp.timelens.data.CallSettings
import `in`.venusapp.timelens.ui.monoScheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class PhoneActivity:ComponentActivity(){
    private var digits by mutableStateOf("")
    private fun read(i:Intent){digits=if(i.data?.scheme=="tel")i.data?.schemeSpecificPart.orEmpty().take(50) else ""}
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);read(intent)}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        read(intent)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme=monoScheme(true)){
                val revision by PhoneSession.revision.collectAsState()
                val service=PhoneSession.service
                val calls=remember(revision){service?.calls.orEmpty().filter { it.state!=Call.STATE_DISCONNECTED }}
                val active=calls.firstOrNull { it.state==Call.STATE_ACTIVE }
                val scope=rememberCoroutineScope()
                var hadCall by remember {mutableStateOf(false)}
                val cfg=remember {CallSettings(this)}
                var showKeys by remember {mutableStateOf(false)}
                val incoming = calls.any { it.state == Call.STATE_RINGING }
                LaunchedEffect(calls.isNotEmpty(), incoming){
                    setTurnScreenOn(incoming)
                    if(calls.isNotEmpty()){hadCall=true;setShowWhenLocked(true)}
                    else if(hadCall)finish()
                }
                Surface(Modifier.fillMaxSize()){
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)){
                        Text(if(calls.isEmpty()) "Phone" else "Call controls",style=MaterialTheme.typography.titleLarge)
                        if(cfg.enabled)Text("Daily balance  ·  "+clockTime(cfg.policy.minutes*60000L-cfg.used()))
                        for(call in calls){
                            val ringing=call.state==Call.STATE_RINGING
                            Text(call.details.handle?.schemeSpecificPart ?: "Private number",style=MaterialTheme.typography.headlineSmall)
                            Text(when(call.state){
                                Call.STATE_RINGING->"Incoming call"
                                Call.STATE_ACTIVE->clockTime(System.currentTimeMillis()-call.details.connectTimeMillis)
                                Call.STATE_HOLDING->"On hold"
                                Call.STATE_SELECT_PHONE_ACCOUNT->"Select SIM"
                                else->"Connecting…"
                            })
                            if(call.state==Call.STATE_SELECT_PHONE_ACCOUNT){
                                val manager=getSystemService(TelecomManager::class.java)
                                val sims=if(checkSelfPermission(Manifest.permission.READ_PHONE_STATE)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                                    manager.callCapablePhoneAccounts else emptyList()
                                if(sims.isEmpty())TextButton({requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE),23)}){Text("Allow SIM access")}
                                sims.forEachIndexed { n,h ->
                                    Button({call.phoneAccountSelected(h,false)}){Text("SIM ${n+1}")}
                                }
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                                if(ringing)Button({call.answer(VideoProfile.STATE_AUDIO_ONLY)}){Text("Answer")}
                                if(call.state==Call.STATE_HOLDING)Button({call.unhold()}){Text("Resume")}
                                if(call.state==Call.STATE_ACTIVE && call.details.can(Call.Details.CAPABILITY_HOLD))
                                    TextButton({call.hold()}){Text("Hold")}
                                Button({if(ringing)call.reject(false,null) else call.disconnect()},
                                    colors=ButtonDefaults.buttonColors(containerColor=androidx.compose.ui.graphics.Color(0xffbb3636),
                                        contentColor=androidx.compose.ui.graphics.Color.White)){Text(if(ringing)"Decline" else "End call")}
                            }
                        }
                        if(active!=null && service!=null){
                            val audio=service.callAudioState
                            Row{
                                TextButton({service.setMuted(audio?.isMuted!=true)}){Text(if(audio?.isMuted==true)"Unmute" else "Mute")}
                                val speaker=audio?.route==CallAudioState.ROUTE_SPEAKER
                                TextButton({service.setAudioRoute(if(speaker)CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)}){Text(if(speaker)"Earpiece" else "Speaker")}
                                TextButton({showKeys=!showKeys}){Text("Keypad")}
                            }
                        }
                        if(calls.isEmpty())Text(digits.ifBlank{"Enter number"},style=MaterialTheme.typography.headlineMedium)
                        if(calls.isEmpty() || (active!=null && showKeys)){
                            for(row in listOf("123","456","789","*0#")){
                                Row(horizontalArrangement=Arrangement.spacedBy(14.dp)){
                                    for(key in row)FilledTonalButton({
                                        if(active==null){if(digits.length<50)digits+=key}
                                        else scope.launch {active.playDtmfTone(key);delay(180);active.stopDtmfTone()}
                                    },Modifier.size(76.dp,58.dp)){Text(key.toString(),style=MaterialTheme.typography.titleLarge)}
                                }
                            }
                        }
                        if(calls.isEmpty()){
                            Row(verticalAlignment=Alignment.CenterVertically){
                                TextButton({if(digits.isEmpty())digits="+"}){Text("+")}
                                Button({dial()},enabled=digits.any(Char::isDigit)){Text("Call")}
                                TextButton({digits=digits.dropLast(1)}){Text("Delete")}
                            }
                        }
                    }
                }
            }
        }
    }
    private fun dial(){
        if(digits.isBlank())return
        if(checkSelfPermission(Manifest.permission.CALL_PHONE)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE),22);return
        }
        val number=digits
        lifecycleScope.launch {
            val blocked=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val cfg=CallSettings(applicationContext)
                val emergency=runCatching {
                    getSystemService(android.telephony.TelephonyManager::class.java).isEmergencyNumber(number)
                }.getOrDefault(true)
                !emergency && cfg.enabled && getSystemService(TelecomManager::class.java).defaultDialerPackage==packageName &&
                    cfg.policy.deny(cfg.normalize(number),cfg.used(),cfg.policy.followPhone &&
                        runCatching {phoneAllowance(applicationContext)?.let { !it.paused && it.left==0L }==true}.getOrDefault(false),false)
            }
            if(blocked)Toast.makeText(this@PhoneActivity,"Call limit reached",Toast.LENGTH_SHORT).show()
            else if(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
                runCatching { getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel",number,null),Bundle()) }
                    .onFailure{Toast.makeText(this@PhoneActivity,"Call unavailable",Toast.LENGTH_SHORT).show()}
        }
    }
}
