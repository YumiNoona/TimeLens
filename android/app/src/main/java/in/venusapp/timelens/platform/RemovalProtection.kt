package `in`.venusapp.timelens.platform

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

data class RemovalStatus(
    val administrator: Boolean = false,
    val managed: Boolean = false,
    val uninstallBlocked: Boolean = false,
    val deviceOwner: Boolean = false,
    val clockProtected: Boolean = false,
    val installsBlocked: Boolean = false,
)

/** Uses Android's explicit administration flow. Never intercepts Settings or uninstall screens. */
class RemovalProtection(private val context: Context) {
    private val manager = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(context, TimeLensAdminReceiver::class.java)

    fun status(): RemovalStatus {
        val active = manager.isAdminActive(admin)
        val managed =
            manager.isDeviceOwnerApp(context.packageName) ||
                manager.isProfileOwnerApp(context.packageName)
        val blocked = if (managed) manager.isUninstallBlocked(admin, context.packageName) else false
        val owner = manager.isDeviceOwnerApp(context.packageName)
        return RemovalStatus(active, managed, blocked, owner, owner &&
            manager.getUserRestrictions(admin).getBoolean(android.os.UserManager.DISALLOW_CONFIG_DATE_TIME),
            owner && manager.getUserRestrictions(admin).getBoolean(android.os.UserManager.DISALLOW_INSTALL_APPS))
    }

    @androidx.annotation.RequiresApi(30)
    fun protectClock(enabled: Boolean) {
        check(manager.isDeviceOwnerApp(context.packageName) && android.os.Build.VERSION.SDK_INT >= 30)
        val key = android.os.UserManager.DISALLOW_CONFIG_DATE_TIME
        if (enabled) {
            manager.setAutoTimeEnabled(admin, true)
            manager.setAutoTimeZoneEnabled(admin, true)
            manager.addUserRestriction(admin, key)
        } else manager.clearUserRestriction(admin, key)
        check(status().clockProtected == enabled)
    }

    fun restrictInstalls(block: Boolean) {
        check(manager.isDeviceOwnerApp(context.packageName))
        val restriction = android.os.UserManager.DISALLOW_INSTALL_APPS
        if (block) manager.addUserRestriction(admin, restriction)
        else manager.clearUserRestriction(admin, restriction)
        check(status().installsBlocked == block)
    }

    fun activationIntent() =
        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            .putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Add an extra Android confirmation step before removal. TimeLens requests no password, lock-screen or device-wipe policies. You can deactivate it in Android Settings.",
            )

    fun setManagedBlock(enabled: Boolean): RemovalStatus {
        check(status().managed) {
            "Android-enforced uninstall blocking requires authorized device or profile ownership."
        }
        manager.setUninstallBlocked(admin, context.packageName, enabled)
        return status().also {
            check(it.uninstallBlocked == enabled) { "Android did not apply this policy." }
        }
    }

    fun removePersonalAdministrator() {
        check(!status().managed) {
            "Use the managed-device release control or contact your administrator."
        }
        manager.removeActiveAdmin(admin)
    }
}

class TimeLensAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "The extra TimeLens removal step will be disabled. You can then uninstall TimeLens using Android Settings."
}
