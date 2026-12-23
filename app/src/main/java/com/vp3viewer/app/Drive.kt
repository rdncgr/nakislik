package com.vp3viewer.app

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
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
import android.view.WindowManager
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.concurrent.ConcurrentHashMap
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
    private const val JOB_DAILY = 2
    private const val DAY = 24 * 60 * 60 * 1000L

    private lateinit var storeOrNull: CategoryStore
    private lateinit var stateOrNull: DriveState
    @Synchronized private fun init(c: Context) {
        if (::storeOrNull.isInitialized) return
        storeOrNull = CategoryStore(File(c.applicationContext.filesDir, "kategoriler"))
        stateOrNull = DriveState(File(c.applicationContext.filesDir, "drive.json"))
    }
    private var notesOrNull: NoteStore? = null
    @Synchronized fun notes(c: Context): NoteStore =
        notesOrNull ?: NoteStore(File(c.applicationContext.filesDir, "notlar.json")).also { notesOrNull = it }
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
        scheduleDaily(c)
        c.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(JOB, ComponentName(c, DriveJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
        )
    }

    /** Hata ya da kapanma yüzünden kalan bir şey varsa uygulama açılmasa da günde bir kez yüklenir. */
    fun scheduleDaily(c: Context) {
        val jobs = c.getSystemService(JobScheduler::class.java)
        // Yeniden kurmak 24 saati baştan başlatır
        if (Prefs(c).driveAccount == null || jobs.getPendingJob(JOB_DAILY) != null) return
        jobs.schedule(JobInfo.Builder(JOB_DAILY, ComponentName(c, DriveJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(DAY).setPersisted(true).build())
    }

    fun disconnect(c: Context) {
        c.getSystemService(JobScheduler::class.java).run { cancel(JOB); cancel(JOB_DAILY) }
        Prefs(c).apply { driveAccount = null; driveError = null; restorePending = false }
        changed()
    }

    fun pending(c: Context) = store(c).let { s -> s.list().sumOf { state(c).pending(s, it).size } }

    /** Yükleme ile geri yükleme aynı anda çalışmasın */
    val lock = Any()

    /** @return iş yeniden denenmeli mi */
    fun sync(c: Context, stopped: () -> Boolean): Boolean {
        val prefs = Prefs(c)
        val account = prefs.driveAccount ?: return false
        var token: String? = null
        try {
            val r = Tasks.await(Identity.getAuthorizationClient(c).authorize(request(account)), 60, TimeUnit.SECONDS)
            token = r.accessToken
            if (r.hasResolution() || token == null)
                throw DriveException("Google izni gerekiyor. Yedek sekmesinde \"Şimdi yedekle\" düğmesine dokunun.", 0, false)
            synchronized(lock) {
                val settings = if (prefs.restorePending) null else prefs.settings()
                DriveSync(store(c), state(c), DriveApi(token), settings, notes(c)).run({ stopped() || prefs.driveAccount != account }, ::changed)
            }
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
    private val running = ConcurrentHashMap<Int, JobParameters>() // anlık ve günlük iş çakışabilir

    override fun onStartJob(p: JobParameters): Boolean {
        running[p.jobId] = p
        worker.execute {
            val retry = Drive.sync(applicationContext) { running[p.jobId] !== p }
            if (running.remove(p.jobId, p)) jobFinished(p, retry)
        }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean { running.remove(p.jobId); return true }
}

/** Google hesabı seçme, izin isteme ve yedekten geri yükleme. [restored] geri yükleme bitince çağrılır. */
class DriveConnect(private val activity: Activity, private val restored: () -> Unit) {
    private companion object { const val REQ_ACCOUNT = 80; const val REQ_CONSENT = 81 }
    private enum class Goal { CONNECT, UPLOAD, RESTORE, RESUME }
    private var account: String? = null
    private var goal = Goal.CONNECT
    private val prefs get() = Prefs(activity)

    fun save(out: Bundle) { out.putString("driveAccount", account); out.putString("driveGoal", goal.name) }
    fun restore(state: Bundle?) {
        account = state?.getString("driveAccount")
        state?.getString("driveGoal")?.let { goal = Goal.valueOf(it) }
    }

    fun connect() {
        goal = Goal.CONNECT
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(
                AccountManager.newChooseAccountIntent(null, null, arrayOf(Drive.ACCOUNT_TYPE), null, null, null, null), REQ_ACCOUNT)
        } catch (e: Exception) { fail(e) }
    }
    fun uploadNow() = start(Goal.UPLOAD)
    fun restoreBackup() = start(Goal.RESTORE)
    /** Geri yükleme sorusu yanıtlanmadan uygulama kapandıysa yeniden sorar. */
    fun resume() { if (prefs.restorePending) start(Goal.RESUME) }

    private fun start(g: Goal) { goal = g; prefs.driveAccount?.let(::authorize) }

    private fun authorize(name: String) {
        account = name
        Identity.getAuthorizationClient(activity).authorize(Drive.request(name))
            .addOnSuccessListener { r ->
                val consent = r.pendingIntent
                if (r.hasResolution() && consent != null) {
                    if (goal != Goal.RESUME) try {
                        @Suppress("DEPRECATION")
                        activity.startIntentSenderForResult(consent.intentSender, REQ_CONSENT, null, 0, 0, 0)
                    } catch (e: Exception) { fail(e) }
                } else connected(r)
            }
            .addOnFailureListener(::fail)
    }

    private fun connected(r: AuthorizationResult) {
        val name = account ?: return
        val token = r.accessToken ?: return fail(DriveException("Google izin vermedi.", 0, false))
        val wait = if (goal == Goal.RESUME) null else
            MaterialAlertDialogBuilder(activity).setMessage("Google Drive denetleniyor…").setCancelable(false).show()
        val api = DriveApi(token)
        val connecting = goal == Goal.CONNECT
        thread {
            val result = try {
                api.email()
                val state = Drive.state(activity)
                if (connecting) {
                    // Başka hesaba geçildiyse önceki hesabın yükleme kaydı geçersizdir
                    if (prefs.driveLast != name) { state.clear(); prefs.driveLast = name }
                    prefs.restorePending = true
                    prefs.driveAccount = name
                }
                prefs.driveError = null
                Result.success(if (goal == Goal.UPLOAD) null else DriveRestore(Drive.store(activity), state, api).find()
                    .also { it.notes?.let(Drive.notes(activity)::merge) })
            } catch (e: Exception) { Result.failure(e) }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                wait?.dismiss()
                Drive.changed()
                result.fold({ found ->
                    when {
                        found == null -> Drive.schedule(activity)
                        !found.isEmpty -> offer(api, found)
                        else -> {
                            prefs.restorePending = false
                            Drive.schedule(activity)
                            if (found.notes != null) restored()
                            if (goal == Goal.RESTORE) message("Geri yüklenecek bir şey yok", "Yedekteki bütün desenler zaten bu telefonda.")
                        }
                    }
                }, ::fail)
            }
        }
    }

    private fun offer(api: DriveApi, found: DriveRestore.Found) {
        MaterialAlertDialogBuilder(activity).setTitle("Yedeğiniz bulundu")
            .setMessage("Bu telefonda olmayan ${found.designs} desen var (${found.categories} kategoride). Geri yüklensin mi?\n\n" +
                "Kumaş rengi, sıralama ve kasnak ayarlarınız da yedekteki gibi olur. Telefondaki desenler silinmez.")
            .setPositiveButton("Geri yükle") { _, _ -> run(api, found) }
            .setNegativeButton("Şimdi değil") { _, _ -> prefs.restorePending = false; Drive.schedule(activity) }
            .setCancelable(false).show()
    }

    private fun run(api: DriveApi, found: DriveRestore.Found) {
        val dialog = MaterialAlertDialogBuilder(activity).setTitle("Geri yükleniyor").setMessage("0 / ${found.designs} desen")
            .setCancelable(false).show()
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            val error = try {
                synchronized(Drive.lock) {
                    DriveRestore(Drive.store(activity), Drive.state(activity), api).run(found) { n ->
                        activity.runOnUiThread { dialog.setMessage("$n / ${found.designs} desen") }
                    }
                }
                found.settings?.let(prefs::apply)
                prefs.restorePending = false
                null
            } catch (e: Exception) { e }
            Drive.schedule(activity.applicationContext)
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                dialog.dismiss()
                restored()
                if (error == null) message("Geri yüklendi", "${found.designs} desen, ${found.categories} kategoriyle birlikte geri geldi.")
                else message("Geri yükleme yarıda kaldı", Drive.explain(error) +
                    "\n\nİnen desenler duruyor. \"Yedekten geri yükle\" dediğinizde kaldığı yerden sürer.")
            }
        }
    }

    private fun message(title: String, text: String) {
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(text).setPositiveButton("Tamam", null).show()
    }

    private fun fail(e: Throwable) {
        if (activity.isDestroyed || goal == Goal.RESUME) return
        message("Google Drive'a bağlanılamadı", Drive.explain(e))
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
