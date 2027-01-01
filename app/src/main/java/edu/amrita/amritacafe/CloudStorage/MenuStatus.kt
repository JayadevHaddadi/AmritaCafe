package edu.amrita.amritacafe.CloudStorage

import android.content.Context
import androidx.preference.PreferenceManager
import edu.amrita.amritacafe.crash.CrashHandler

/**
 * Remembers, per menu, when it was last downloaded and whether downloads are failing, so the main
 * screen can say so. Builds 80116-80119 silently showed the last saved menu for 8 weeks.
 */
object MenuStatus {
    private const val MINUTE = 60 * 1000L
    private const val DAY = 24 * 60 * MINUTE

    // A tablet without internet keeps working from its saved menu, so only mention it after a day.
    private const val OFFLINE_GRACE = DAY

    // Skip one-off server hiccups, and send at most one report a day.
    private const val REPORT_AFTER = 5 * MINUTE
    private const val REPORT_INTERVAL = DAY
    private const val LAST_REPORT = "menu_last_problem_report"

    private fun okKey(menu: String) = "menu_ok_at:$menu"
    private fun failingKey(menu: String) = "menu_failing_since:$menu"
    private fun problemKey(menu: String) = "menu_problem:$menu"

    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    fun record(context: Context, menu: String, result: MenuDownload, now: Long = System.currentTimeMillis()) {
        val prefs = prefs(context)
        val editor = prefs.edit()
        when (result) {
            is MenuDownload.Updated ->
                editor.putLong(okKey(menu), now).remove(failingKey(menu)).remove(problemKey(menu))
            is MenuDownload.Failed -> {
                if (!prefs.contains(failingKey(menu))) editor.putLong(failingKey(menu), now)
                editor.putString(problemKey(menu), result.problem)
            }
        }
        editor.apply()
    }

    fun isFailing(context: Context, menu: String) = prefs(context).contains(failingKey(menu))

    /** What is wrong with this menu, or null if it is offline or fine. */
    fun problem(context: Context, menu: String): String? = prefs(context).getString(problemKey(menu), null)

    /** Short line for the main screen, or null when there is nothing worth showing. */
    fun warning(context: Context, menu: String, now: Long = System.currentTimeMillis()): String? {
        if (!isFailing(context, menu)) return null
        val lastOk = prefs(context).getLong(okKey(menu), 0L)
        val since = if (lastOk > 0L) lastOk else prefs(context).getLong(failingKey(menu), now)
        if (problem(context, menu) == null && now - since < OFFLINE_GRACE) return null
        return if (lastOk > 0L) "⚠ Menu last updated ${age(now - lastOk)}" else "⚠ Menu is not updating"
    }

    private fun age(millis: Long): String {
        val minutes = millis / MINUTE
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 24 * 60 -> "${minutes / 60} h ago"
            minutes < 48 * 60 -> "1 day ago"
            else -> "${minutes / (24 * 60)} days ago"
        }
    }

    /** Sends a lasting menu problem to the Crash Logs sheet. Returns true if it was reported. */
    fun reportIfNeeded(context: Context, menu: String, now: Long = System.currentTimeMillis()): Boolean {
        val problem = problem(context, menu) ?: return false
        val prefs = prefs(context)
        if (now - prefs.getLong(failingKey(menu), now) < REPORT_AFTER) return false
        if (now - prefs.getLong(LAST_REPORT, 0L) < REPORT_INTERVAL) return false
        prefs.edit().putLong(LAST_REPORT, now).apply()
        CrashHandler.reportProblem(context, "Menu \"$menu\" is not updating: $problem")
        return true
    }
}
