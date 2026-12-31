package `in`.venusapp.timelens.platform

import android.content.Context
import android.content.Intent

object AppSafety {
    const val PAYMENT_EXTRAS = "payment_extras"
    fun paymentApps(context: Context) = `in`.venusapp.timelens.domain.PaymentApps.defaults +
        context.getSharedPreferences("timelens", 0).getStringSet(PAYMENT_EXTRAS, emptySet()).orEmpty()

    fun protectedPackages(context: Context): Set<String> {
        val home =
            context.packageManager
                .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                ?.activityInfo
                ?.packageName
        val settings =
            context.packageManager
                .resolveActivity(Intent(android.provider.Settings.ACTION_SETTINGS), 0)
                ?.activityInfo
                ?.packageName
        val dialer =
            context
                .getSystemService(android.telecom.TelecomManager::class.java)
                ?.defaultDialerPackage
        return setOfNotNull(
            context.packageName,
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.phone",
            "com.android.emergency",
            "com.android.incallui",
            context.getSystemService(android.telecom.TelecomManager::class.java)?.systemDialerPackage,
            android.provider.Settings.Secure.getString(context.contentResolver,
                android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/'),
            "com.android.server.telecom",
            home,
            settings,
            dialer,
        ) + paymentApps(context)
    }
}
