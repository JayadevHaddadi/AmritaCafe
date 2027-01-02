package edu.amrita.amritacafe.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.preference.PreferenceManager
import edu.amrita.amritacafe.activities.MainActivity

/** Hears how an automatic update went, and reopens the app afterwards. */
class UpdateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_STATUS -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_SUCCESS) return
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                    try {
                        context.packageManager.packageInstaller.abandonSession(id)
                    } catch (e: Exception) {
                        Log.w("UpdateReceiver", "Could not abandon session $id: $e")
                    }
                }
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                AutoUpdater.silentInstallFailed(
                    context.applicationContext, intent.getIntExtra(EXTRA_VERSION, 0), "status $status, $message"
                )
            }
            // Android only allows this if "Display over other apps" is on; otherwise it does nothing.
            Intent.ACTION_MY_PACKAGE_REPLACED -> try {
                val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                val reopen = prefs.getBoolean(AutoUpdater.REOPEN, false)
                prefs.edit().remove(AutoUpdater.REOPEN).apply()
                if (reopen) {
                    context.startActivity(
                        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            } catch (e: Exception) {
                Log.w("UpdateReceiver", "Could not reopen the app: $e")
            }
        }
    }

    companion object {
        const val ACTION_STATUS = "edu.amrita.amritacafe.UPDATE_STATUS"
        const val EXTRA_VERSION = "version"
    }
}
