package me.hyunseob.droidpod;

/**
 * The bank, payment, card, securities and sign-in apps a phone in Korea is
 * likely to have. A fresh install starts with them protected; after that they
 * are entries of the owner's list like any other, to switch off or keep. An
 * entry for an app that is not installed does nothing.
 */
final class MoneyApps {
    static final String[] PRESET = {
        // Payment and simple banks
        "viva.republica.toss",
        "com.kakaobank.channel",
        "com.kakaopay.app",
        "com.kbankwith.smartbank",
        "com.nhnent.payapp",
        "com.samsung.android.spay",
        "com.samsung.android.spaylite",
        "com.google.android.apps.walletnfcrel",
        "com.lge.lgpay",
        "com.ssg.serviceapp.android.egiftcertificate",
        // Banks
        "com.kbstar.*",
        "com.shinhan.*",
        "com.wooribank.*",
        "com.hanabank.*",
        "com.kebhana.*",
        "com.ibk.*",
        "nh.smart.*",
        "com.nonghyup.*",
        "com.epost.*",
        "com.smg.spbs",
        "kr.co.citibank.citimobile",
        "com.scbank.ma30",
        "kr.co.busanbank.mbp",
        "com.knb.psb",
        "com.kdb.*",
        "com.suhyup.*",
        // Cards
        "com.kbcard.*",
        "com.shcard.smartpay",
        "kr.co.samsungcard.mpocket",
        "com.hyundaicard.*",
        "com.lcacapp",
        "com.lcacApp",
        "com.wooricard.*",
        "com.hanaskcard.*",
        "kvp.jjy.MispAndroid320",
        // Securities and coins
        "com.kiwoom.*",
        "com.miraeasset.*",
        "com.truefriend.*",
        "com.samsungpop.*",
        "com.nhinvest.*",
        "com.dunamu.exchange",
        "com.btckorea.bithumb",
        "coinone.co.kr.official",
        // Who the owner is
        "com.sktelecom.tauth",
        "com.kt.ktauth",
        "com.lguplus.smartotp",
        "kr.go.mobileid",
        "com.samsung.android.samsungpass",
        "com.samsung.android.samsungpassautofill",
        "com.google.android.apps.authenticator2",
        "com.azure.authenticator",
        "com.authy.authy",
        "com.x8bit.bitwarden",
        "com.onepassword.android",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "proton.android.pass",
        "com.okta.android.auth",
        // Abroad
        "com.paypal.android.p2pmobile",
        "com.binance.dev",
        "com.coinbase.android",
        "io.metamask",
    };

    private MoneyApps() {
    }
}
