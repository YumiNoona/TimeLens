package family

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

    @Synchronized fun begin(store:SharedPreferences, code:String) {
        require(code.length==24 && Wire.decode(code).size==18)
        val pair=Wire.keys()
        check(store.edit().putString("invite",code).putLong("until",System.currentTimeMillis()+600000)
            .putString("public",Wire.encode(pair.public.encoded)).putString("private",Wire.encode(pair.private.encoded)).commit())
    }

    fun pair(store:SharedPreferences,parent:Boolean) {
        val code=store.getString("invite",null) ?: return
        val now=System.currentTimeMillis()
        if(store.getLong("until",0)<now)return
        val local=store.getString("public",null) ?: return
        val privateKey=store.getString("private",null) ?: return
        val json=exchange(code,parent,JSONObject().put("key",local).put("at",now)) ?: return
        if(json.optLong("at") !in now-600000..now+90000)return
        val peer=json.getString("key")
        require(peer!=local)
        val secret=Wire.agree(code,privateKey,peer)
        synchronized(this) {
            if(store.getString("public",null)==local) {
                check(store.edit().putString("secret",secret).remove("private").remove("public")
                    .remove("until").remove("invite").commit())
            }
        }
    }
}
