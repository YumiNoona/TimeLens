package family

import androidx.core.content.edit
import family.commitChecked

import android.content.SharedPreferences
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

object Relay {
    private const val endpoint="https://timelens.venusapp.in/api/family"
    fun exchange(secret:String, parent:Boolean, outgoing:JSONObject?, clear:Boolean=false):JSONObject? {
        val side=if(parent)"parent" else "child"
        val body=JSONObject().put("side",side)
        if(clear)body.put("clear",true) else {
            val packet=Wire.seal(secret,side,requireNotNull(outgoing).toString())
            require(packet.length<=24000)
            body.put("packet",packet)
        }
        val conn=URL(endpoint).openConnection() as HttpsURLConnection
        try {
            conn.connectTimeout=6500
            conn.readTimeout=8500
            conn.instanceFollowRedirects=false
            conn.requestMethod="POST"
            conn.setRequestProperty("Authorization","Bearer "+Wire.address(secret))
            conn.setRequestProperty("Content-Type","application/json")
            conn.doOutput=true
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            check(conn.responseCode==200)
            val json=JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            if(json.isNull("packet"))return null
            return JSONObject(Wire.open(secret, if(parent)"child" else "parent",json.getString("packet")))
        } finally { conn.disconnect() }
    }

    @Synchronized fun begin(store:SharedPreferences, code:String=Wire.shortCode()) {
        require(!store.contains("secret"))
        val pair=Wire.keys()
        check(store.commitChecked { putString("invite",code).putLong("until",System.currentTimeMillis()+Wire.lifetime)
            .remove("candidate").putString("public",Wire.encode(pair.public.encoded))
            .putString("private",Wire.encode(pair.private.encoded)) })
    }

    data class Proposal(val secret:String,val until:Long)
    // Nothing identifying the child is sent until the numbers have been checked.
    suspend fun propose(code:String):Proposal {
        val room=Wire.rendezvous(code)
        val keys=Wire.keys()
        val local=Wire.encode(keys.public.encoded)
        repeat(5){
            val now=System.currentTimeMillis()
            val reply=exchange(room,false,JSONObject().put("key",local).put("at",now))
            if(reply!=null && reply.optLong("until")-System.currentTimeMillis() in 1..Wire.lifetime){
                val secret=Wire.agree(room,Wire.encode(keys.private.encoded),reply.getString("key"))
                // Wait for proof the parent received this specific child's public key.
                val until=reply.getLong("until")
                repeat(8){
                    kotlinx.coroutines.delay(1250)
                    check(System.currentTimeMillis()<until)
                    val ready=exchange(secret,false,JSONObject().put("checking",true))
                    if(ready?.optLong("ready")==until)return Proposal(secret,until)
                }
                error("No matching parent")
            }
            kotlinx.coroutines.delay(1600)
        }
        error("No active invitation")
    }

    fun poll(store:SharedPreferences) {
        val code=store.getString("invite",null) ?: return
        val until=store.getLong("until",0)
        if(until-System.currentTimeMillis() !in 1..Wire.lifetime)return
        val local=store.getString("public",null) ?: return
        val privateKey=store.getString("private",null) ?: return
        val room=Wire.rendezvous(code)
        val json=exchange(room,true,JSONObject().put("key",local).put("until",until)) ?: return
        if(json.optLong("at") !in until-Wire.lifetime..until)return
        val secret=Wire.agree(room,privateKey,json.getString("key"))
        synchronized(this){
            if(store.getString("public",null)==local && System.currentTimeMillis()<until)
                store.edit { putString("candidate",secret) }
        }
    }

    @Synchronized fun accept(store:SharedPreferences,secret:String):Boolean {
        if(store.getString("candidate",null)!=secret || store.getLong("until",0)<=System.currentTimeMillis())return false
        return store.commitChecked { putString("secret",secret).remove("private").remove("public")
            .remove("until").remove("invite").remove("candidate") }
    }
}
