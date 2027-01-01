package edu.amrita.amritacafe.CloudStorage

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.android.volley.Network
import com.android.volley.RequestQueue
import com.android.volley.VolleyError
import com.android.volley.toolbox.NoCache
import edu.amrita.amritacafe.IO.getListOfMenu
import edu.amrita.amritacafe.crash.CrashHandler
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A menu that isn't updating must be visible, and a bad menu must never replace a good one or crash the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MenuStatusTest {

    private lateinit var context: Context
    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private val t0 = 1_800_000_000_000L
    private val offline = MenuDownload.Failed(null)
    private val broken = MenuDownload.Failed("the menu server sent an unreadable answer")
    private val goodCsv = "PIZZA,,\nCheese Pizza,CH PZA,150\n,,\nOlive Pizza,OLV PZA,200"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.filesDir.listFiles()?.forEach { it.delete() }
        useRequestQueue(RequestQueue(NoCache(), Network { throw VolleyError("no network in tests") }))
    }

    @After
    fun tearDown() = useRequestQueue(null)

    /** reportIfNeeded uploads to the live Crash Logs sheet, so give it a queue that is never started. */
    private fun useRequestQueue(queue: RequestQueue?) {
        SharedRequestQueue::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, queue)
    }

    private fun response(csv: String) = JSONObject().put("status", "success").put("data", csv).toString()
    private fun save(csv: String) = MenuSync.saveMenu(context, "Lunch\\Dinner", response(csv))
    private val saved get() = File(context.filesDir, "Lunch_Dinner.csv")

    @Test
    fun goodMenuIsSavedAndShowsNoWarning() {
        assertEquals(MenuDownload.Updated, save(goodCsv))
        assertEquals(listOf(150f, 200f), getListOfMenu(saved).map { it.price })
        MenuStatus.record(context, "A", MenuDownload.Updated, t0)
        assertNull(MenuStatus.warning(context, "A", t0 + 30 * day))
    }

    @Test
    fun orderScriptAnsweringInsteadOfMenuScriptIsAProblem() {
        // What builds 80116-80119 received.
        val result = MenuSync.saveMenu(context, "Breakfast", "<html>TypeError: Cannot read properties of null</html>")
        assertTrue((result as MenuDownload.Failed).problem != null)
    }

    @Test
    fun badPriceKeepsTheLastGoodMenuAndNamesTheItem() {
        save(goodCsv)
        val result = save("PIZZA,,\nCheese Pizza,CH PZA,60/-\nOlive Pizza,OLV PZA,210") as MenuDownload.Failed
        assertTrue(result.problem.orEmpty().contains("Cheese Pizza"))
        assertEquals(goodCsv, saved.readText())
    }

    @Test
    fun emptyMenuKeepsTheLastGoodMenu() {
        save(goodCsv)
        assertTrue(save("") is MenuDownload.Failed)
        assertEquals(goodCsv, saved.readText())
    }

    @Test
    fun badMenuSavedByAnOlderVersionDoesNotCrash() {
        saved.writeText("PIZZA,,\nCheese Pizza,CH PZA,60/-\nOlive Pizza,OLV PZA,210")
        assertEquals(listOf(210f), getListOfMenu(saved).map { it.price })
    }

    @Test
    fun brokenServerWarnsAtOnceAndClearsAfterASuccess() {
        MenuStatus.record(context, "A", MenuDownload.Updated, t0)
        MenuStatus.record(context, "A", broken, t0 + 3 * day)
        assertEquals("⚠ Menu last updated 3 days ago", MenuStatus.warning(context, "A", t0 + 3 * day))
        assertNull(MenuStatus.warning(context, "B", t0 + 3 * day))
        MenuStatus.record(context, "A", MenuDownload.Updated, t0 + 4 * day)
        assertNull(MenuStatus.warning(context, "A", t0 + 4 * day))
    }

    @Test
    fun brokenServerWarnsEvenIfTheMenuNeverUpdated() {
        MenuStatus.record(context, "A", broken, t0)
        assertEquals("⚠ Menu is not updating", MenuStatus.warning(context, "A", t0))
    }

    @Test
    fun noInternetOnlyWarnsAfterADay() {
        MenuStatus.record(context, "A", MenuDownload.Updated, t0)
        MenuStatus.record(context, "A", offline, t0 + minute)
        assertNull(MenuStatus.warning(context, "A", t0 + day - 1))
        assertEquals("⚠ Menu last updated 1 day ago", MenuStatus.warning(context, "A", t0 + day))
    }

    @Test
    fun lastingProblemIsReportedOnceADay() {
        MenuStatus.record(context, "A", broken, t0)
        assertFalse(MenuStatus.reportIfNeeded(context, "A", t0 + minute))
        assertTrue(MenuStatus.reportIfNeeded(context, "A", t0 + 6 * minute))
        assertTrue(CrashHandler.getCrashLogs(context).contains("Menu \"A\" is not updating"))
        assertFalse(MenuStatus.reportIfNeeded(context, "A", t0 + 20 * minute))
        assertTrue(MenuStatus.reportIfNeeded(context, "A", t0 + 2 * day))
    }

    @Test
    fun noInternetIsNeverReported() {
        MenuStatus.record(context, "A", offline, t0)
        assertFalse(MenuStatus.reportIfNeeded(context, "A", t0 + 5 * day))
    }
}
