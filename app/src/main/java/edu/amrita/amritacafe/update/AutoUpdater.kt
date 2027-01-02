package edu.amrita.amritacafe.update

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.preference.PreferenceManager
import edu.amrita.amritacafe.BuildConfig
import edu.amrita.amritacafe.activities.UpdateChecker
import edu.amrita.amritacafe.activities.UpdateChecker.ReleaseInfo
import edu.amrita.amritacafe.crash.CrashHandler
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Keeps the tablet on the newest full release (or beta, if Beta Updates is on) without anyone tapping
 * anything: downloads in the background and installs while the tablet is idle. Android 12+ lets an app
 * update itself silently. Where that isn't possible, the old popup is shown instead.
 */
object AutoUpdater {
    private const val TAG = "AutoUpdater"
    const val IDLE_BEFORE_INSTALL = 15 * 60 * 1000L
    private const val CHECK_INTERVAL = 60 * 60 * 1000L
    private const val RETRY_INTERVAL = 5 * 60 * 1000L
    // Google Play Protect may be asking someone to confirm: don't stack up more of its screens.
    private const val INSTALL_TIMEOUT = 12 * 60 * 60 * 1000L

    // A version that Android refused to install silently is offered with the popup instead.
    private const val NEEDS_POPUP = "update_needs_popup"

    // Only reopen the app after an update if it was in front, not if it was closed.
    const val REOPEN = "reopen_after_update"

    private var nextCheck = 0L
    private var installStarted = 0L
    @Volatile
    private var downloading = false
    private val main = Handler(Looper.getMainLooper())

    /** The order screen, while it exists. */
    interface OrderScreen {
        /** How long it has been unused; 0 while it is in use. */
        fun idleFor(): Long

        /** Whether it is what people see (or would see after waking the tablet). */
        fun isInFront(): Boolean
    }

    var screen: OrderScreen? = null

    /** Called every minute and whenever the app comes to the front. */
    fun tick(activity: Activity, now: Long = System.currentTimeMillis()) {
        if (installIfIdle(activity.applicationContext, now)) return
        if (now < nextCheck || downloading) return
        nextCheck = now + RETRY_INTERVAL
        UpdateChecker.fetchRecentReleases(activity, onResult = { releases ->
            nextCheck = now + CHECK_INTERVAL
            val beta = PreferenceManager.getDefaultSharedPreferences(activity).getBoolean("beta_updates", false)
            val release = pickUpdate(releases, beta, BuildConfig.VERSION_CODE)
            when {
                release == null -> Unit
                canInstallSilently(activity, release.versionCode) -> download(activity.applicationContext, release)
                else -> UpdateChecker.offerUpdate(activity, release)
            }
        }, onError = { Log.d(TAG, "Could not check for updates: $it") })
    }

    /** Checks, downloads and installs while the app may be closed. Calls [done] when there is nothing left to do. */
    fun runInBackground(context: Context, now: Long = System.currentTimeMillis(), done: () -> Unit) {
        if (installIfIdle(context, now, done)) return
        UpdateChecker.fetchRecentReleases(context, onResult = { releases ->
            val beta = PreferenceManager.getDefaultSharedPreferences(context).getBoolean("beta_updates", false)
            val release = pickUpdate(releases, beta, BuildConfig.VERSION_CODE)
            if (release != null && canInstallSilently(context, release.versionCode)) {
                download(context, release) { if (!installIfIdle(context, now, done)) done() }
            } else {
                done()
            }
        }, onError = { done() })
    }

    /** Returns true if a downloaded update is being installed. Without an order screen, nobody is using the app. */
    private fun installIfIdle(context: Context, now: Long, done: () -> Unit = {}): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val ready = readyUpdate(context) ?: return false
        if ((screen?.idleFor() ?: Long.MAX_VALUE) < IDLE_BEFORE_INSTALL) return false
        if (now - installStarted <= INSTALL_TIMEOUT) return false
        installStarted = now
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(REOPEN, screen?.isInFront() ?: false).commit()
        install(context, ready, done)
        return true
    }

    /** The internet just came back: don't wait for the next hourly check. */
    fun checkSoon() {
        nextCheck = 0L
    }

    internal fun pickUpdate(releases: List<ReleaseInfo>, betaUser: Boolean, current: Int): ReleaseInfo? =
        releases.filter { betaUser || !it.isPrerelease }.maxByOrNull { it.versionCode }?.takeIf { it.versionCode > current }

    private fun canInstallSilently(context: Context, version: Int): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.packageManager.canRequestPackageInstalls() &&
            PreferenceManager.getDefaultSharedPreferences(context).getInt(NEEDS_POPUP, 0) != version

    private fun updateDir(context: Context) = File(context.filesDir, "updates")

    /** The downloaded update waiting to be installed. Also deletes leftovers of versions already installed. */
    private fun readyUpdate(context: Context): File? {
        var ready: File? = null
        updateDir(context).listFiles { f -> f.extension == "apk" }?.forEach { file ->
            val version = file.nameWithoutExtension.toIntOrNull() ?: 0
            if (version <= BuildConfig.VERSION_CODE) file.delete()
            else if (canInstallSilently(context, version)) ready = file
        }
        return ready
    }

    private fun download(context: Context, release: ReleaseInfo, done: () -> Unit = {}) {
        val target = File(updateDir(context), "${release.versionCode}.apk")
        if (target.exists() || downloading) {
            done()
            return
        }
        downloading = true
        thread(name = "update-download") {
            val part = File(target.path + ".part")
            try {
                target.parentFile?.deleteRecursively()
                target.parentFile?.mkdirs()
                val connection = URL(release.apkUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 30000
                connection.readTimeout = 60000
                connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                if (isVersion(context, part, release.versionCode) && part.renameTo(target)) {
                    Log.d(TAG, "Build ${release.versionCode} downloaded, installing when idle")
                } else {
                    Log.w(TAG, "Downloaded file is not build ${release.versionCode}")
                    part.delete()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Update download failed: $e")
                part.delete()
                main.post { nextCheck = System.currentTimeMillis() + RETRY_INTERVAL }
            } finally {
                downloading = false
                main.post(done)
            }
        }
    }

    /** Guards against a cut-off download or a wrong file. Android itself checks the signature. */
    private fun isVersion(context: Context, file: File, version: Int): Boolean {
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0) ?: return false
        @Suppress("DEPRECATION")
        return info.packageName == context.packageName && info.versionCode == version
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun install(context: Context, apk: File, done: () -> Unit) {
        thread(name = "update-install") {
            val version = apk.nameWithoutExtension.toIntOrNull() ?: 0
            try {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(context.packageName)
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("update", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val intent = Intent(context, UpdateReceiver::class.java)
                        .setAction(UpdateReceiver.ACTION_STATUS)
                        .putExtra(UpdateReceiver.EXTRA_VERSION, version)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
                }
            } catch (e: Exception) {
                silentInstallFailed(context, version, e.toString())
            }
            main.post(done)
        }
    }

    /** Falls back to the popup for this version, so a tablet can never get stuck retrying. */
    internal fun silentInstallFailed(context: Context, version: Int, reason: String) {
        Log.w(TAG, "Build $version could not be installed silently: $reason")
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (prefs.getInt(NEEDS_POPUP, 0) == version) return // Android reports a cancelled install twice.
        prefs.edit().putInt(NEEDS_POPUP, version).apply()
        File(updateDir(context), "$version.apk").delete()
        main.post { nextCheck = 0L }
        CrashHandler.reportProblem(context, "Automatic update to $version failed: $reason")
    }
}
