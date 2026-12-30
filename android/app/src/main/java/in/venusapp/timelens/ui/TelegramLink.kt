package `in`.venusapp.timelens.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import `in`.venusapp.timelens.platform.CloudFamily
import kotlinx.coroutines.*

@Composable internal fun TelegramLink(cloud:CloudFamily,now:Long,active:Boolean,changed:()->Unit){
    val c=LocalContext.current
    val s=cloud.store
    val scope=rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf(s.getString("label","").orEmpty()) }
    var proof by remember {mutableStateOf("")}
    var error by remember {mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    val choices=linkedMapOf("usage" to "Activity and daily history","location" to "Precise location on request",
        "limits" to "Status and rule list","control" to "Create phone limits and change rules","lock" to "Family breaks")
    var rights by remember {mutableStateOf(s.getStringSet("rights",setOf("usage","limits")).orEmpty().toSet())}
    val code=s.getString("code",null)
    val left=(s.getLong("expires",0)-now)/1000
    fun change(next:Set<String>){
        rights=next
        if(cloud.connected)s.edit().putStringSet("rights",rights.toSet()).apply()
    }
    fun submit(confirm:Boolean){
        if(busy)return
        busy=true
        error=""
        val name=label.trim()
        val digits=proof
        val selected=rights
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){
                    if(confirm)cloud.confirm(digits,selected) else cloud.invite(name)
                }
                if(result.has("error"))error=result.getString("error")
                else if(result.optBoolean("removed"))error="Expired. Create a fresh code."
                else if(confirm && cloud.connected){
                    proof=""
                    expanded=false
                    changed()
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){error="Unable to reach Telegram setup. Try again."}
            finally{busy=false}
        }
    }
    SettingsGroup("Telegram"){
        val linked=cloud.connected
        if(linked)Text(s.getString("label","").orEmpty()+" · "+if(active)s.getString("status","Connecting…") else "Linked · Start sharing below")
        OutlinedButton({expanded=!expanded},enabled=!busy,modifier=Modifier.fillMaxWidth()){
            Text(if(expanded)"Close" else if(linked)"Manage Telegram" else "Link Telegram")
        }
        if(expanded){
            if(!linked && active)Text("Stop sharing below before adding another connection.")
            else{
                Text("Cloudflare processes bot requests. Telegram keeps replies in the linked private chat. Share only with a trusted parent.",style=MaterialTheme.typography.bodySmall)
                if(!linked){
                    OutlinedTextField(label,{label=it.take(24)},label={Text("Device nickname")},enabled=!busy && (code==null || left<=0),singleLine=true)
                    if(code==null || left<=0){
                        Button({submit(false)},enabled=label.isNotBlank() && !busy){Text(if(code==null)"Create code" else "Code expired · Try again")}
                    }else{
                        Text("Send to @TimeLensFamilyBot on the parent’s phone")
                        Text("/pair $code",style=MaterialTheme.typography.headlineMedium)
                        Text("Expires in $left seconds")
                        OutlinedTextField(proof,{proof=it.filter { ch->ch in '0'..'9' }.take(6)},enabled=!busy,
                            label={Text("Six digits from Telegram")},singleLine=true)
                    }
                }
                if(linked || (code!=null && left>0)){
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        Text("All access",Modifier.weight(1f))
                        Switch(rights.containsAll(choices.keys),{change(if(it)choices.keys.toSet() else emptySet())},enabled=!busy)
                    }
                    for((id,title)in choices)Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        Text(title,Modifier.weight(1f))
                        Switch(id in rights,{
                            var next=if(it)rights+id else rights-id
                            if(it && id=="control")next=next+"limits"
                            if(!it && id=="limits")next=next-"control"
                            change(next)
                        },enabled=!busy)
                    }
                    if(!linked)Button({submit(true)},enabled=!busy && proof.length==6){Text("Confirm parent")}
                    if("location" in rights || "lock" in rights)Text("Also enable live location or family breaks below to use them.",style=MaterialTheme.typography.bodySmall)
                }
                if(linked || code!=null)TextButton({
                    cloud.disconnect()
                    changed()
                    expanded=false
                    proof=""
                    rights=setOf("usage","limits")
                    error=""
                },enabled=!busy){Text(if(linked)"Unlink and stop sharing" else "Cancel pairing")}
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            }
        }
    }
}
