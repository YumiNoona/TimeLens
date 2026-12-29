package family

import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.security.*
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONObject

class ParentActivity : ComponentActivity() {
    private val store by lazy { getSharedPreferences("profiles", MODE_PRIVATE) }
    private val keys by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }
    private fun createKey(id: String) {
        KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
            initialize(KeyGenParameterSpec.Builder(id, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKeyPair()
    }
    private fun share(text: String) {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(intent, "Send privately"))
    }
    private fun browse(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { android.widget.Toast.makeText(this,"Open this link in a browser", android.widget.Toast.LENGTH_LONG).show() }
    }
    private fun readSummary(uri: Uri): String {
        val data = requireNotNull(contentResolver.openInputStream(uri)).use {
            val buffer = ByteArray(8192)
            val output = java.io.ByteArrayOutputStream()
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 8_000_000)
                output.write(buffer, 0, count)
            }
            JSONObject(output.toString("UTF-8"))
        }
        val date = java.time.LocalDate.parse(data.getString("date"))
        val minutes = data.getLong("appMilliseconds") / 60000
        val apps = data.getJSONArray("apps")
        val top = List(apps.length()) { apps.getJSONObject(it) }
            .sortedByDescending { it.getLong("durationMilliseconds") }.take(5)
        return buildString {
            append("$date  ·  ${minutes / 60}h ${minutes % 60}m\n")
            append("${data.getInt("appSwitches")} switches  ·  ${data.getInt("blocks")} blocks")
            top.forEach { append("\n${it.getString("label").take(42)}  ·  ${it.getLong("durationMilliseconds") / 60000} min") }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary=Color(0xff175849),
                surface=Color(0xfffafbf8), background=Color(0xfffafbf8))) {
                Surface(Modifier.fillMaxSize()) { Home() }
            }
        }
    }

    @Composable private fun Home() {
        val scope = rememberCoroutineScope()
        fun ids() = store.getStringSet("children", emptySet()).orEmpty().sortedBy { store.getString(it, "") }
        var profiles by remember { mutableStateOf(ids()) }
        var selected by remember { mutableStateOf(profiles.firstOrNull()) }
        var add by remember { mutableStateOf(false) }
        var name by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("TIMELENS   /   PARENT", style=MaterialTheme.typography.labelLarge, color=MaterialTheme.colorScheme.primary)
            Text("Family", style=MaterialTheme.typography.headlineLarge)
            if (profiles.isEmpty()) Text("Create a profile for each phone. Pair it in TimeLens → Settings → Family.")
            profiles.chunked(2).forEach { row ->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    row.forEach { id -> FilterChip(selected == id, { selected = id }, {
                        Text(store.getString(id, "").orEmpty(), maxLines=1)
                    }, Modifier.weight(1f)) }
                }
            }
            TextButton({ add = true }) { Text("+ Add child") }
            if (error.isNotEmpty()) Text(error, color=MaterialTheme.colorScheme.error)
            selected?.let { id -> key(id) {
                Profile(id) {
                    keys.deleteEntry(id)
                    store.edit().remove(id).remove("report$id").remove("link$id")
                        .putStringSet("children", profiles.toSet() - id).apply()
                    profiles = ids()
                    selected = profiles.firstOrNull()
                }
            } }
            HorizontalDivider()
            Text("Location and school alerts", style=MaterialTheme.typography.titleLarge)
            Text("In Family Link, select each child under Location. Add School in Family places to get arrival and departure alerts.")
            Button({
                val launch = packageManager.getLaunchIntentForPackage("com.google.android.apps.kids.familylink")
                if (launch != null) startActivity(launch) else browse("https://play.google.com/store/apps/details?id=com.google.android.apps.kids.familylink")
            }, Modifier.fillMaxWidth()) { Text("Open Family Link") }
            TextButton({ browse("https://support.google.com/families/answer/7103413") }) { Text("Set up location sharing") }
        }
        if (add) AlertDialog(onDismissRequest={ add=false }, title={ Text("New child profile") },
            text={ OutlinedTextField(name,{ name=it.take(24) },label={Text("Name or nickname")},singleLine=true) },
            confirmButton={ TextButton({
                val id = UUID.randomUUID().toString()
                val label = name.trim()
                add=false
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { createKey(id) } }.onSuccess {
                        store.edit().putString(id,label).putStringSet("children",profiles.toSet()+id).apply()
                        selected=id
                        profiles=ids()
                        error=""
                        name=""
                    }.onFailure { error="Could not create a signing key on this device." }
                }
            },enabled=name.isNotBlank() && profiles.none { store.getString(it,"").equals(name.trim(),true) }) { Text("Create") } },
            dismissButton={TextButton({add=false}){Text("Cancel")}})
    }

    @Suppress("DEPRECATION")
    @Composable private fun Profile(id: String, remove: () -> Unit) {
        val scope = rememberCoroutineScope()
        var group by remember { mutableStateOf("") }
        var minutes by remember { mutableIntStateOf(15) }
        var link by remember { mutableStateOf(store.getString("link$id","").orEmpty()) }
        var summary by remember { mutableStateOf(store.getString("report$id","").orEmpty()) }
        var error by remember { mutableStateOf("") }
        var deleting by remember { mutableStateOf(false) }
        var pending by remember { mutableStateOf<Approval.Bonus?>(null) }
        val unlock = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val bonus = pending
            pending = null
            if (result.resultCode == RESULT_OK && bonus != null) runCatching {
                share(Approval.issue(keys.getKey(id,null) as PrivateKey, bonus.copy(time=System.currentTimeMillis())))
            }.onFailure { error="Unable to sign. Pair a new profile." }
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                runCatching { withContext(Dispatchers.IO) { readSummary(uri) } }.onSuccess {
                    summary=it
                    store.edit().putString("report$id",it).apply()
                    error=""
                }.onFailure { error="Choose a TimeLens daily JSON report under 8 MB." }
            }
        }
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("Today’s bonus",style=MaterialTheme.typography.titleLarge)
                Text("Leave blank for whole phone. Send 0 to restore the regular limit.")
                OutlinedTextField(group,{group=it.take(36)},label={Text("Exact app group name")},singleLine=true,modifier=Modifier.fillMaxWidth())
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(0,15,30,60).forEach { value ->
                        FilterChip(minutes==value,{minutes=value},{Text("${value}m")})
                    }
                }
                FilterChip(minutes == -1, { minutes = -1 }, { Text("Pause this limit for today") })
                Button({
                    val action = if (minutes == -1) "Pause today’s limit" else "Approve $minutes min"
                    val prompt=getSystemService(KeyguardManager::class.java)
                        .createConfirmDeviceCredentialIntent("TimeLens Parent","$action for ${store.getString(id,"")}")
                    if(prompt == null) error="Set an Android screen lock before sending approvals."
                    else {
                        pending=Approval.Bonus(0,group.trim(),minutes)
                        unlock.launch(prompt)
                    }
                },Modifier.fillMaxWidth()) { Text("Approve and share") }
                Text("Paste in TimeLens → Family within 30 minutes.",style=MaterialTheme.typography.bodySmall)
                TextButton({ runCatching { share(Approval.pairing(keys.getCertificate(id).publicKey)) }
                    .onFailure { error="Pairing key missing. Create a new profile." }
                }){ Text("Share pairing code") }
            }
        }
        Text("Shared reports",style=MaterialTheme.typography.titleLarge)
        if(summary.isNotEmpty()) Text(summary)
        OutlinedButton({ picker.launch(arrayOf("application/json","text/plain","application/octet-stream")) },
            Modifier.fillMaxWidth()) { Text("Import daily JSON summary") }
        OutlinedTextField(link,{link=it.trim().take(512)},label={Text("Shared Google Drive folder link")},modifier=Modifier.fillMaxWidth(),maxLines=2)
        TextButton({
            val uri=Uri.parse(link)
            if (uri.scheme=="https" && uri.host=="drive.google.com" && uri.path.orEmpty().contains("/folders/")) {
                store.edit().putString("link$id",link).apply()
                browse(link)
            } else error="Use a private Google Drive folder shared with your account."
        }){Text("Save and open Drive folder")}
        if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
        TextButton({deleting=true}){ Text("Remove profile") }
        if(deleting) AlertDialog(onDismissRequest={deleting=false},title={Text("Remove profile and signing key?")},
            text={Text("Unpair on the child’s phone too. Drive sharing stays under your Google account.")},
            confirmButton={TextButton({deleting=false;remove()}){Text("Remove")}},
            dismissButton={TextButton({deleting=false}){Text("Cancel")}})
    }
}
