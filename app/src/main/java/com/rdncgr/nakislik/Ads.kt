package com.rdncgr.nakislik

import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import com.google.android.libraries.ads.mobile.sdk.MobileAds
import com.google.android.libraries.ads.mobile.sdk.banner.AdSize
import com.google.android.libraries.ads.mobile.sdk.banner.AdView
import com.google.android.libraries.ads.mobile.sdk.banner.BannerAd
import com.google.android.libraries.ads.mobile.sdk.banner.BannerAdRequest
import com.google.android.libraries.ads.mobile.sdk.common.AdLoadCallback
import com.google.android.libraries.ads.mobile.sdk.common.LoadAdError
import com.google.android.libraries.ads.mobile.sdk.initialization.InitializationConfig
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlin.concurrent.thread

/**
 * Listenin altındaki tek reklam şeridi. Rıza gereken ülkelerde önce Google'ın rıza penceresi çıkar; rıza alınmadan
 * reklam kitaplığı başlatılmaz. Kimlikler app/build.gradle.kts'den gelir; şerit kimliği boşsa hiçbir şey yapmaz.
 */
class Ads(private val activity: AppCompatActivity, private val holder: ViewGroup) {
    private companion object {
        val on = BuildConfig.AD_BANNER.isNotEmpty()
        const val RETRY_MS = 60_000L
        const val MIN_HEIGHT_DP = 480
    }

    private val consent: ConsentInformation? = if (on) UserMessagingPlatform.getConsentInformation(activity) else null
    private var view: AdView? = null
    private var started = false
    private var ready = false
    private var loaded = false
    private var wanted = false
    private var width = 0

    /** Kullanıcı kararını sonradan değiştirebilmeli (GDPR) */
    val hasChoices get() = consent?.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    fun start() {
        val c = consent ?: return
        c.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            if (!activity.isDestroyed) UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { begin() }
        }, { begin() }) // internet yoksa önceki karar geçerlidir
        begin()
    }

    fun showChoices() = UserMessagingPlatform.showPrivacyOptionsForm(activity) { begin() }

    /** Yatay tutulan telefonda şerit listeyi kapatır; orada hiç gösterilmez */
    private val room get() = activity.resources.configuration.screenHeightDp >= MIN_HEIGHT_DP

    /** Şerit yalnızca ekranda desen varken görünür */
    fun want(show: Boolean) {
        wanted = show
        holder.visibility = if (show && loaded && room) View.VISIBLE else View.GONE
    }

    private fun begin() {
        if (started || consent?.canRequestAds() != true || activity.isDestroyed) return
        started = true
        thread {
            MobileAds.initialize(activity.applicationContext, InitializationConfig.Builder(BuildConfig.AD_APP).build())
            activity.runOnUiThread { ready = true; load() }
        }
    }

    private fun load() {
        if (activity.isDestroyed || !room) return
        view?.destroy()
        val ad = AdView(activity).also { view = it }
        holder.removeAllViews()
        holder.addView(ad)
        width = activity.resources.configuration.screenWidthDp
        val size = if (activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            AdSize.Companion.getLandscapeAnchoredAdaptiveBannerAdSize(activity, width) else AdSize.Companion.getPortraitAnchoredAdaptiveBannerAdSize(activity, width)
        ad.loadAd(BannerAdRequest.Builder(BuildConfig.AD_BANNER, size).build(), object : AdLoadCallback<BannerAd> {
            override fun onAdLoaded(ad: BannerAd) = activity.runOnUiThread { loaded = true; want(wanted) }
            override fun onAdFailedToLoad(adError: LoadAdError) {
                holder.postDelayed({ if (!loaded) load() }, RETRY_MS)
            }
        })
    }

    /** Ekran döndü ya da pencere boyutu değişti: şerit yeni genişliğe göre yeniden istenir */
    fun resized() {
        val reload = ready && room && width != activity.resources.configuration.screenWidthDp
        if (reload) loaded = false
        want(wanted)
        if (reload) load()
    }

    fun stop() { view?.destroy(); view = null }
}
