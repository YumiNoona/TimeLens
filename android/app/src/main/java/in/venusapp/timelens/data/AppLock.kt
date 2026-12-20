package `in`.venusapp.timelens.data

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
            check(store.edit().putString("hash", hash).remove("attempts").remove("retryAt").commit())
        }
    }

    fun verify(pin: String): Boolean = synchronized(mutex) {
        if (!enabled || System.currentTimeMillis() < retryAt) return false
        val ok = PinSecurity.verify(pin, store.getString("hash", "").orEmpty())
        val attempts = if (ok) 0 else store.getInt("attempts", 0) + 1
        store.edit()
            .putInt("attempts", attempts % 5)
            .putLong("retryAt", if (attempts >= 5) System.currentTimeMillis() + 60_000 else 0L)
            .commit()
        ok
    }

    private companion object { val mutex = Any() }
}
