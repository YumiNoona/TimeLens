package `in`.venusapp.timelens.domain

// Match exact package names. App labels, name fragments and UPI intent handlers
// are too broad to grant automatic exemptions from blocking.
object PaymentApps {
    val defaults = setOf(
        "com.google.android.apps.nbu.paisa.user", "com.google.android.apps.walletnfcrel",
        "com.google.android.apps.nbu.paisa.merchant", "com.phonepe.app", "com.phonepe.app.business",
        "net.one97.paytm", "com.paytm.business", "in.org.npci.upiapp",
        "com.samsung.android.spay", "com.samsung.android.spaymini", "com.paypal.android.p2pmobile",
        "com.dreamplug.androidapp", "com.mobikwik_new", "com.freecharge.android",
        "com.fampay.in", "com.naviapp",
        "com.sbi.lotusintouch", "com.sbi.SBIFreedomPlus", "com.sbi.upi", "com.sbi.SBISecure",
        "com.snapwork.hdfc", "com.hdfcbank.mobilebanking", "com.csam.icici.bank.imobile",
        "com.axis.mobile", "com.msf.kbank.mobile", "com.kotak811mobilebankingapp.instantsavingsupiscanandpayrecharge",
        "com.bankofbaroda.mconnect", "com.canarabank.mobility", "com.Version1",
        "com.unionbankofindia.umobile", "com.idfcfirstbank.optimus", "com.fedbank.activity",
        "com.rblbank.mobank", "com.yesbank.retail", "com.boi.ua.android",
        "com.infrasoft.uboi", "com.indusind.indusmobile", "com.sbi.sbicard",
        "com.icicibank.pockets", "com.sliceit.android", "money.bharatpe.app",
    )
}
