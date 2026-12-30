package family

import java.security.*
import java.security.spec.*
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.*

/** The invitation protects only the initial public-key exchange. Each handset
 * retains its own private key until pairing, then only the session secret. */
object Wire {
    private val random = SecureRandom()
    fun encode(b:ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun decode(s:String) = Base64.getUrlDecoder().decode(s)
    fun invite() = encode(ByteArray(18).also(random::nextBytes))
    const val lifetime = 180_000L
    const val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    fun shortCode():String {
        while(true){
            val code=List(5){alphabet[random.nextInt(alphabet.length)]}.joinToString("")
            if(code.any(Char::isDigit) && code.any(Char::isLetter))return code
        }
    }
    // Short code locates a rendezvous only. Compare the ECDH session on both devices.
    fun rendezvous(code:String):String {
        require(code.length==5 && code.all { it in alphabet })
        return encode(MessageDigest.getInstance("SHA-256").digest("TimeJudge-pair-v2/$code".toByteArray()))
    }
    fun matchNumber(secret:String):String {
        val value=java.nio.ByteBuffer.wrap(mac(secret,"compare-pair-v2".toByteArray())).int
        return ((value and Int.MAX_VALUE)%1000000).toString().padStart(6,'0')
    }
    fun keys() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private fun mac(secret:String, data:ByteArray):ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(decode(secret),"HmacSHA256"))
        doFinal(data)
    }
    fun agree(code:String, privateKey:String, publicKey:String):String {
        val factory = KeyFactory.getInstance("EC")
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(factory.generatePrivate(PKCS8EncodedKeySpec(decode(privateKey))))
            doPhase(factory.generatePublic(X509EncodedKeySpec(decode(publicKey))),true)
            generateSecret()
        }
        return encode(mac(code, shared))
    }
    fun address(secret:String) = encode(mac(secret,"TimeLens-v3-channel".toByteArray()))
    private fun key(secret:String,side:String) = SecretKeySpec(mac(secret,"TimeLens-v3-$side".toByteArray()),"AES")
    fun seal(secret:String,side:String,message:String):String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(secret,side))
        return encode(cipher.iv + cipher.doFinal(message.toByteArray()))
    }
    fun open(secret:String,side:String,packet:String):String {
        val b=decode(packet)
        require(b.size in 28..18000)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(secret,side),GCMParameterSpec(128,b,0,12))
        return String(cipher.doFinal(b,12,b.size-12),Charsets.UTF_8)
    }
}
