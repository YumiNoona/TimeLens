package `in`.venusapp.timelens.data

import androidx.core.content.edit
import family.commitChecked

import android.content.Context
import `in`.venusapp.timelens.domain.PinSecurity

/** Independent of the PIN used for changes to blocking rules. */
class AppLock(context: Context) {
    val store = context.getSharedPreferences("app_lock", Context.MODE_PRIVATE)
    val enabled get() = store.getString("hash", "").orEmpty().isNotEmpty()
    val retryAt get() = store.getLong("retryAt", 0L)

    fun set(pin: String?) {
        val hash = pin?.let(PinSecurity::hash)
        synchronized(mutex) {
            check(store.commitChecked {
                putString("hash",hash).remove("dashboardVisible").remove("attempts").remove("retryAt")
                if(hash==null)remove("recovery")
            })
        }
    }

    val hasRecovery get()=store.contains("recovery")
    private fun answer(email:String,password:String)=email.trim().lowercase()+"\n"+password
    fun enroll(pin:String,email:String,password:String):Boolean=synchronized(mutex){
        if(!verify(pin) || password.length !in 12..128 || !android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches())return false
        store.commitChecked { putString("recovery",PinSecurity.hashSecret(answer(email,password))) }
    }
    fun recover(email:String,password:String,newPin:String):Boolean=synchronized(mutex){
        if(!hasRecovery || !checkValue(answer(email,password),"recovery"))return false
        check(store.commitChecked { putString("hash",PinSecurity.hash(newPin)).remove("recovery")
            .remove("attempts").remove("retryAt") })
        true
    }
    fun verify(pin:String)=checkValue(pin,"hash")
    private fun checkValue(pin: String,key:String): Boolean = synchronized(mutex) {
        if (!enabled || System.currentTimeMillis() < retryAt) return false
        val ok = PinSecurity.verify(pin, store.getString(key, "").orEmpty())
        val attempts = if (ok) 0 else store.getInt("attempts", 0) + 1
        store.edit(commit = true) { putInt("attempts", attempts % 5)
            .putLong("retryAt", if (attempts >= 5) System.currentTimeMillis() + 60_000 else 0L) }
        ok
    }

    private companion object { val mutex = Any() }
}
