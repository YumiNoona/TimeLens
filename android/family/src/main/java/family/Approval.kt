package family

import java.security.*
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** One key per child. Only the parent device holds the signing key. */
object Approval {
    private fun encode(value: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(value)
    private fun decode(text: String) = Base64.getUrlDecoder().decode(text)
    fun pairing(key: PublicKey) = "TLPAIR." + encode(key.encoded)
    fun parse(text: String): PublicKey {
        require(text.startsWith("TLPAIR.") && text.length < 250)
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(text.substringAfter('.'))))
    }
    data class Bonus(val time: Long, val group: String, val minutes: Int)
    fun issue(key: PrivateKey, bonus: Bonus): String {
        require(bonus.group.length <= 36 && bonus.minutes in -1..240)
        val payload = "TL1.${bonus.time}.${bonus.minutes}." + encode(bonus.group.toByteArray())
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(key)
            update(payload.toByteArray())
        }.sign()
        return payload + "." + encode(signature)
    }
    fun verify(publicKey: String, text: String, now: Long, last: Long): Bonus {
        require(text.length <= 512)
        val parts = text.split('.')
        require(parts.size == 5 && parts.first() == "TL1")
        val valid = Signature.getInstance("SHA256withECDSA").run {
            initVerify(parse(publicKey))
            update(text.substringBeforeLast('.').toByteArray())
            verify(decode(parts.last()))
        }
        require(valid)
        val time = parts[1].toLong()
        require(time > last && time in (now - 30 * 60000L)..(now + 60000L))
        val amount = parts[2].toInt()
        require(amount in -1..240)
        return Bonus(time, String(decode(parts[3]), Charsets.UTF_8), amount)
    }
}
