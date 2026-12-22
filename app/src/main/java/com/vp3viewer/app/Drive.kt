package com.vp3viewer.app

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.app.AlertDialog
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Kategoriler ve Drive bağlantısının uygulama genelindeki tek hali. */
object Drive {
    // Yalnızca bu uygulamanın oluşturduğu dosyalara erişim; Drive'daki diğer dosyalar görülemez
    private const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val ACCOUNT_TYPE = "com.google"
    private const val JOB = 1

    private lateinit var storeOrNull: CategoryStore
    private lateinit var stateOrNull: DriveState
    @Synchronized private fun init(c: Context) {
        if (::storeOrNull.isInitialized) return
        storeOrNull = CategoryStore(File(c.applicationContext.filesDir, "kategoriler"))
        stateOrNull = DriveState(File(c.applicationContext.filesDir, "drive.json"))
    }
    fun store(c: Context): CategoryStore { init(c); return storeOrNull }
    fun state(c: Context): DriveState { init(c); return stateOrNull }

    private val main = Handler(Looper.getMainLooper())
    /** Yükleme ilerleyince ana iş parçacığında çağrılır. */
    var listener: (() -> Unit)? = null
    fun changed() { main.post { listener?.invoke() } }

    fun request(account: String): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(SCOPE))).setAccount(Account(account, ACCOUNT_TYPE)).build()

    /** Yüklenecek desen varsa, internet olunca çalışacak işi kurar. */
    fun schedule(c: Context) {
        if (Prefs(c).driveAccount == null) return
        c.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(JOB, ComponentName(c, DriveJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
        )
    }

    fun disconnect(c: Context) {
        c.getSystemService(JobScheduler::class.java).cancel(JOB)
        Prefs(c).apply { driveAccount = null; driveError = null }
        changed()
    }

    fun pending(c: Context) = store(c).let { s -> s.list().sumOf { state(c).pending(s, it).size } }

    /** @return iş yeniden denenmeli mi */
    fun sync(c: Context, stopped: () -> Boolean): Boolean {
        val prefs = Prefs(c)
        val account = prefs.driveAccount ?: return false
        var token: String? = null
        try {
            val r = Tasks.await(Identity.getAuthorizationClient(c).authorize(request(account)), 60, TimeUnit.SECONDS)
            token = r.accessToken
            if (r.hasResolution() || token == null)
                throw DriveException("Google izni gerekiyor. Menüden Google Drive'ı açıp yeniden bağlanın.", 0, false)
            DriveSync(store(c), state(c), DriveApi(token)).run({ stopped() || prefs.driveAccount != account }, ::changed)
            prefs.driveError = null
            return false
        } catch (e: Exception) {
            if (e is DriveException && e.status == 401 && token != null) try { GoogleAuthUtil.clearToken(c, token) } catch (_: Exception) {}
            if (prefs.driveAccount == account && !stopped()) prefs.driveError = explain(e)
            return e !is DriveException && !isSetupError(e) || e is DriveException && e.retry
        } finally {
            changed()
        }
    }

    private fun isSetupError(e: Throwable): Boolean {
        val m = generateSequence(e) { it.cause }.joinToString { it.message.orEmpty() }
        return "28444" in m || "Developer console" in m || Regex("(^|\\W)10: ").containsMatchIn(m)
    }

    fun explain(e: Throwable): String {
        val x = if (e is ExecutionException) e.cause ?: e else e
        return when {
            x is DriveException -> x.message!!
            isSetupError(x) -> "Google Cloud kurulumu eksik ya da hatalı (paket adı / SHA-1)."
            "28433" in x.message.orEmpty() -> "Bu Google hesabı telefonda bulunamadı."
            else -> "Google'a bağlanılamadı (${x.message ?: x.javaClass.simpleName})."
        }
    }
}

class DriveJob : JobService() {
    private companion object { val worker = Executors.newSingleThreadExecutor() } // aynı anda tek yükleme
    @Volatile private var running: JobParameters? = null

    override fun onStartJob(p: JobParameters): Boolean {
        running = p
        worker.execute {
            val retry = Drive.sync(applicationContext) { running !== p }
            if (running === p) jobFinished(p, retry)
        }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean { running = null; return true }
}

/** Google hesabı seçme, izin isteme ve Drive durum penceresi. */
class DriveConnect(private val activity: Activity) {
    private companion object { const val REQ_ACCOUNT = 80; const val REQ_CONSENT = 81 }
    private var account: String? = null

    fun save(out: Bundle) = out.putString("driveAccount", account)
    fun restore(state: Bundle?) { account = state?.getString("driveAccount") }

    fun showDialog() {
        val prefs = Prefs(activity)
        val current = prefs.driveAccount
        val b = AlertDialog.Builder(activity).setTitle("Google Drive")
        if (current == null) {
            b.setMessage("Bağlandığınızda kategorilerinizdeki desenler Drive'da \"${DriveSync.ROOT}\" klasörüne, her kategori kendi " +
                "klasörüne gelecek şekilde otomatik yüklenir.\n\nUygulama yalnızca kendi yüklediği dosyaları görebilir; " +
                "Drive'ınızdaki diğer dosyalara erişemez.")
                .setPositiveButton("Bağlan") { _, _ -> chooseAccount() }.setNegativeButton("Vazgeç", null).show()
            return
        }
        val left = Drive.pending(activity)
        b.setMessage(buildString {
            append("Bağlı hesap: $current\n\n")
            append(if (left == 0) "Bütün desenler yüklendi." else "Yüklenmeyi bekleyen: $left desen")
            prefs.driveError?.let { append("\n\nSon sorun: $it") }
            append("\n\nKategoriden çıkardığınız desenler Drive'dan silinmez.")
        })
        b.setPositiveButton("Şimdi yükle") { _, _ -> authorize(current) }
        b.setNegativeButton("Kapat", null)
        b.setNeutralButton("Bağlantıyı kes") { _, _ -> Drive.disconnect(activity) }
        b.show()
    }

    @Suppress("DEPRECATION")
    private fun chooseAccount() = try {
        activity.startActivityForResult(
            AccountManager.newChooseAccountIntent(null, null, arrayOf(Drive.ACCOUNT_TYPE), null, null, null, null), REQ_ACCOUNT)
    } catch (e: Exception) { fail(e) }

    private fun authorize(name: String) {
        account = name
        Identity.getAuthorizationClient(activity).authorize(Drive.request(name))
            .addOnSuccessListener { r ->
                val consent = r.pendingIntent
                if (r.hasResolution() && consent != null) try {
                    @Suppress("DEPRECATION")
                    activity.startIntentSenderForResult(consent.intentSender, REQ_CONSENT, null, 0, 0, 0)
                } catch (e: Exception) { fail(e) } else connected(r)
            }
            .addOnFailureListener(::fail)
    }

    private fun connected(r: AuthorizationResult) {
        val name = account ?: return
        val token = r.accessToken ?: return fail(DriveException("Google izin vermedi.", 0, false))
        thread {
            val error = try { DriveApi(token).email(); null } catch (e: Exception) { e }
            activity.runOnUiThread {
                if (error != null) { fail(error); return@runOnUiThread }
                val prefs = Prefs(activity)
                // Başka hesaba geçildiyse önceki hesabın yükleme kaydı geçersizdir
                if (prefs.driveLast != name) { Drive.state(activity).clear(); prefs.driveLast = name }
                prefs.driveAccount = name
                prefs.driveError = null
                Drive.schedule(activity)
                Drive.changed()
            }
        }
    }

    private fun fail(e: Exception) {
        if (activity.isDestroyed) return
        AlertDialog.Builder(activity).setTitle("Google Drive'a bağlanılamadı").setMessage(Drive.explain(e))
            .setPositiveButton("Tamam", null).show()
    }

    fun onResult(request: Int, result: Int, data: Intent?): Boolean {
        when (request) {
            REQ_ACCOUNT -> data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
                ?.let { if (result == Activity.RESULT_OK) authorize(it) }
            REQ_CONSENT -> try {
                if (data != null) connected(Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data))
            } catch (e: Exception) {
                // Kullanıcı vazgeçtiyse sessiz kal
                if (result == Activity.RESULT_OK || (e as? com.google.android.gms.common.api.ApiException)?.statusCode != 16 ||
                    "28444" in e.message.orEmpty()) fail(e)
            }
            else -> return false
        }
        return true
    }
}
