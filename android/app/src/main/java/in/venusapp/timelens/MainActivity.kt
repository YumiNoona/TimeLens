package `in`.venusapp.timelens

import android.content.SharedPreferences
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import `in`.venusapp.timelens.data.AppLock
import `in`.venusapp.timelens.data.OnlineBackup
import `in`.venusapp.timelens.data.DailyReports
import `in`.venusapp.timelens.data.DriveSync
import `in`.venusapp.timelens.platform.BackgroundTasks
import `in`.venusapp.timelens.ui.*
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private val lock by lazy { AppLock(applicationContext) }
    // An unlocked session is deliberately never saved across activity recreation.
    private var locked by mutableStateOf(true)
    private var generation by mutableIntStateOf(0)
    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "hash" || key == null) resetSession()
    }

    private fun resetSession() {
        generation++
        locked = lock.enabled
        if (locked) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lock.store.registerOnSharedPreferenceChangeListener(changes)
        resetSession()
        BackgroundTasks.setup(this)
        setContent {
            val pages = rememberSaveableStateHolder()
            if (locked) {
                val session = generation
                key(session) {
                    UnlockScreen(lock) {
                        if (session == generation && lifecycle.currentState == Lifecycle.State.RESUMED)
                            locked = false
                    }
                }
            } else pages.SaveableStateProvider("unlocked") { TimeLensApp() }
        }
    }

    override fun onPause() {
        if (lock.enabled) resetSession()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            DailyReports(applicationContext).runDue()
            OnlineBackup(applicationContext).runDue()
            // Catch up if Android delayed the scheduled job while the device was asleep.
            // DriveSync serializes jobs and persists failures for the settings screen.
            runCatching { DriveSync(applicationContext).runDue() }
        }
    }

    override fun onDestroy() {
        lock.store.unregisterOnSharedPreferenceChangeListener(changes)
        super.onDestroy()
    }
}
