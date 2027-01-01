package edu.amrita.amritacafe.crash

import android.content.Context
import android.os.Build
import android.util.Log
import edu.amrita.amritacafe.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashHandler {
    private const val TAG = "CrashHandler"
    private const val CRASH_FILE_NAME = "crash_logs.txt"
    private const val MAX_LOG_SIZE = 100 * 1024 // 100 KB max

    fun init(context: Context) {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val survivable = isSurvivablePrinterSdkCrash(thread, throwable)
            try {
                if (!survivable || shouldReportSdkCrash(context)) {
                    recordCrash(context.applicationContext, thread, throwable, handled = survivable)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to record crash: ${e.message}", e)
            } finally {
                if (survivable) {
                    // Let only the Hoin SDK's worker thread die; keep the app (and the order on screen) alive.
                    Log.e(TAG, "Contained Hoin printer SDK crash on thread ${thread.name}: $throwable")
                } else {
                    defaultHandler?.uncaughtException(thread, throwable)
                }
            }
        }
    }

    /**
     * The Hoin Bluetooth SDK (bundled .aar, no source) runs its own AcceptThread / ConnectThread and
     * dereferences a null socket when Bluetooth is off, unavailable or not permitted - e.g.
     * "BluetoothServerSocket.accept() on a null object reference" (109 reports from Canteen 3 on 80113).
     * Those exceptions only end that SDK worker thread; they must not take down the whole app.
     */
    internal fun isSurvivablePrinterSdkCrash(thread: Thread, throwable: Throwable): Boolean {
        if (thread === android.os.Looper.getMainLooper()?.thread) return false
        if (throwable !is NullPointerException && throwable !is java.io.IOException && throwable !is SecurityException) return false
        val top = throwable.stackTrace.firstOrNull() ?: return false
        return top.className.startsWith("com.hoin.") || top.className.startsWith("com.example.hoinprinterlib.")
    }

    /** The SDK does this every time Bluetooth is off, so once a day is enough. */
    internal fun shouldReportSdkCrash(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
        if (now - prefs.getLong("last_sdk_crash_report", 0L) < 24 * 60 * 60 * 1000L) return false
        prefs.edit().putLong("last_sdk_crash_report", now).apply()
        return true
    }

    private fun recordCrash(context: Context, thread: Thread, throwable: Throwable, handled: Boolean = false) {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        throwable.printStackTrace(pw)
        val stackTrace = sw.toString()

        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val crashReport = buildString {
            append("========================================\n")
            if (handled) append("HANDLED (app kept running)\n")
            append("TIME: $time\n")
            append("APP VERSION: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
            append("DEVICE: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})\n")
            append("THREAD: ${thread.name} (id: ${thread.id})\n")
            append("EXCEPTION: ${throwable.javaClass.name}: ${throwable.message}\n")
            append("STACKTRACE:\n$stackTrace\n")
            append("========================================\n\n")
        }

        try {
            val file = File(context.filesDir, CRASH_FILE_NAME)
            val existing = if (file.exists()) file.readText() else ""
            val combined = (crashReport + existing).take(MAX_LOG_SIZE)
            file.writeText(combined, Charsets.UTF_8)
            Log.e(TAG, "Recorded crash report to $file")
        } catch (e: Exception) {
            Log.e(TAG, "Failed writing crash to file: ${e.message}")
        }
    }

    /** Sends a problem that isn't a crash to the same Crash Logs sheet. */
    fun reportProblem(context: Context, message: String) {
        recordCrash(context, Thread.currentThread(), Exception(message), handled = true)
        uploadPendingCrashLogs(context)
    }

    fun getCrashLogs(context: Context): String {
        val file = File(context.filesDir, CRASH_FILE_NAME)
        return if (file.exists()) file.readText(Charsets.UTF_8).trim() else ""
    }

    fun clearCrashLogs(context: Context): Boolean {
        val file = File(context.filesDir, CRASH_FILE_NAME)
        return if (file.exists()) file.delete() else true
    }

    fun uploadPendingCrashLogs(context: Context) {
        val file = File(context.filesDir, CRASH_FILE_NAME)
        if (!file.exists() || file.length() == 0L) return

        val content = try {
            file.readText(Charsets.UTF_8).trim()
        } catch (e: Exception) {
            return
        }

        if (content.isEmpty()) return

        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
        val tabletName = prefs.getString("tablet name", "Unknown") ?: "Unknown"

        val json = org.json.JSONObject().apply {
            put("action", "reportCrash")
            put("tablet", tabletName)
            put("appVersion", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            put("deviceInfo", "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            // Sheets reads text starting with "=" as a formula and shows #ERROR!, so start with a word.
            put("stackTrace", "REPORT\n$content")
        }

        val url = edu.amrita.amritacafe.CloudStorage.getOrderScriptUrl()
        val requestQueue = edu.amrita.amritacafe.CloudStorage.SharedRequestQueue.get(context)
        val stringRequest = object : com.android.volley.toolbox.StringRequest(
            Method.POST,
            url,
            { response ->
                try {
                    val res = org.json.JSONObject(response)
                    if (res.optString("status") == "success") {
                        file.delete()
                        Log.d(TAG, "Crash logs successfully uploaded to Google Sheets and cleared locally.")
                    }
                } catch (e: Exception) {
                    // Not parsed or error, leave on disk
                }
            },
            { error ->
                Log.w(TAG, "Could not upload crash logs to Google Sheets (${error.message}). Will retry next launch.")
            }
        ) {
            override fun getBodyContentType(): String = "application/json; charset=utf-8"
            override fun getBody(): ByteArray = json.toString().toByteArray(Charsets.UTF_8)
        }

        stringRequest.retryPolicy = com.android.volley.DefaultRetryPolicy(
            30000,
            0,
            com.android.volley.DefaultRetryPolicy.DEFAULT_BACKOFF_MULT
        )
        requestQueue.add(stringRequest)
    }
}
