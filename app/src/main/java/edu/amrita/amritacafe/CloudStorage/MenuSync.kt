package edu.amrita.amritacafe.CloudStorage

import android.content.Context
import android.util.Log
import androidx.preference.PreferenceManager
import com.android.volley.DefaultRetryPolicy
import com.android.volley.Request
import com.android.volley.VolleyError
import com.android.volley.toolbox.StringRequest
import edu.amrita.amritacafe.BuildConfig
import edu.amrita.amritacafe.IO.CSVFileManager
import edu.amrita.amritacafe.IO.findMenuProblem
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder

sealed class MenuDownload {
    object Updated : MenuDownload()

    /** [problem] says what is wrong, or is null if the tablet simply couldn't connect. */
    data class Failed(val problem: String?) : MenuDownload()
}

object MenuSync {
    private const val TAG = "MenuSync"

    data class MenuSyncResult(
        val totalMenus: Int,
        val successCount: Int,
        val failedMenus: List<String>,
        val problem: String? = null
    )

    // Apps Script cold starts can take 5-10 seconds, more when several menus load at once.
    private fun retryPolicy() = DefaultRetryPolicy(45000, 1, DefaultRetryPolicy.DEFAULT_BACKOFF_MULT)

    /** An HTTP error means the script is broken; anything else means we couldn't connect. */
    private fun problemOf(error: VolleyError): String? =
        error.networkResponse?.let { "the menu server returned error ${it.statusCode}" }

    fun forceUpdateAllMenus(context: Context, onComplete: (MenuSyncResult) -> Unit) {
        val appContext = context.applicationContext
        val listRequest = StringRequest(
            Request.Method.GET,
            BuildConfig.MENU_SCRIPT_URL,
            { response ->
                val names = mutableListOf<String>()
                try {
                    val sheetNamesArray = JSONObject(response).optJSONArray("sheetNames")
                    if (sheetNamesArray != null) {
                        for (i in 0 until sheetNamesArray.length()) {
                            names.add(sheetNamesArray.getString(i))
                        }
                    }
                } catch (e: JSONException) {
                    Log.e(TAG, "Error parsing menu list during force update", e)
                }

                if (names.isEmpty()) {
                    onComplete(MenuSyncResult(0, 0, emptyList(), "the menu server sent no menus"))
                    return@StringRequest
                }

                PreferenceManager.getDefaultSharedPreferences(appContext).edit()
                    .putString("cached_sheet_names", names.joinToString(","))
                    .apply()

                var remaining = names.size
                var successCount = 0
                val failedMenus = mutableListOf<String>()
                names.forEach { name ->
                    downloadMenu(appContext, name) { result ->
                        when (result) {
                            is MenuDownload.Updated -> successCount++
                            is MenuDownload.Failed -> failedMenus.add("$name: ${result.problem ?: "no connection"}")
                        }
                        remaining--
                        if (remaining == 0) {
                            onComplete(MenuSyncResult(names.size, successCount, failedMenus))
                        }
                    }
                }
            },
            { error ->
                Log.e(TAG, "Error fetching menu list during force update: $error")
                onComplete(MenuSyncResult(0, 0, emptyList(), problemOf(error)))
            }
        )
        listRequest.retryPolicy = retryPolicy()
        SharedRequestQueue.get(appContext).add(listRequest)
    }

    /** Downloads one menu and saves it, but only if the app can read it. Calls back on the main thread. */
    fun downloadMenu(context: Context, sheetName: String, onDone: (MenuDownload) -> Unit) {
        val appContext = context.applicationContext
        val finish = { result: MenuDownload ->
            if (result is MenuDownload.Failed) Log.w(TAG, "Menu $sheetName not updated: ${result.problem ?: "no connection"}")
            MenuStatus.record(appContext, sheetName, result)
            onDone(result)
        }
        // Use 'sheetName' to match FetchMenus.gs
        val url = "${BuildConfig.MENU_SCRIPT_URL}?sheetName=${URLEncoder.encode(sheetName, "UTF-8")}"
        val request = StringRequest(
            Request.Method.GET,
            url,
            { response -> finish(saveMenu(appContext, sheetName, response)) },
            { error -> finish(MenuDownload.Failed(problemOf(error))) }
        )
        request.retryPolicy = retryPolicy()
        SharedRequestQueue.get(appContext).add(request)
    }

    internal fun saveMenu(context: Context, sheetName: String, response: String): MenuDownload {
        val json = try {
            JSONObject(response)
        } catch (e: JSONException) {
            return MenuDownload.Failed("the menu server sent an unreadable answer")
        }
        if (json.optString("status") != "success") {
            return MenuDownload.Failed(json.optString("message", "the menu server reported an error"))
        }
        val csvData = json.optString("data", "")
        findMenuProblem(csvData)?.let { return MenuDownload.Failed(it) }

        val fileName = "${sheetName.replace("[\\\\/]".toRegex(), "_")}.csv"
        return if (CSVFileManager.saveCSV(context, fileName, csvData)) MenuDownload.Updated
        else MenuDownload.Failed("the tablet could not save the menu")
    }
}
