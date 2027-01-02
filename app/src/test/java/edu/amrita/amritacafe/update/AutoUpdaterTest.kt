package edu.amrita.amritacafe.update

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import edu.amrita.amritacafe.R
import edu.amrita.amritacafe.activities.UpdateChecker
import edu.amrita.amritacafe.activities.UpdateChecker.ReleaseInfo
import edu.amrita.amritacafe.crash.CrashHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Tablets must get the right version, and the update popup must always take "Later" for an answer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoUpdaterTest {

    private fun release(version: Int, beta: Boolean = false) =
        ReleaseInfo("$version", "Build $version", beta, version, "https://example.invalid/$version.apk", "")

    @Before
    fun setUp() {
        PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext()).edit().clear().commit()
        ShadowDialog.reset()
    }

    @Test
    fun standardTabletsNeverGetBetas() {
        val releases = listOf(release(12, beta = true), release(11), release(10))
        assertEquals(11, AutoUpdater.pickUpdate(releases, betaUser = false, current = 10)?.versionCode)
        assertEquals(12, AutoUpdater.pickUpdate(releases, betaUser = true, current = 10)?.versionCode)
    }

    @Test
    fun neverGoesBackToAnOlderVersion() {
        val releases = listOf(release(12, beta = true), release(11))
        assertNull(AutoUpdater.pickUpdate(releases, betaUser = false, current = 11))
        assertNull(AutoUpdater.pickUpdate(releases, betaUser = false, current = 12))
        assertNull(AutoUpdater.pickUpdate(emptyList(), betaUser = true, current = 12))
    }

    private fun screen(): Activity = Robolectric.buildActivity(AppCompatActivity::class.java).also {
        it.get().setTheme(R.style.AppTheme)
    }.setup().get()

    private fun popup() = ShadowDialog.getLatestDialog() as AlertDialog?

    @Test
    fun laterKeepsThePopupAwayForADay() {
        val activity = screen()
        UpdateChecker.offerUpdate(activity, release(99))
        assertNotNull(popup())
        popup()?.getButton(DialogInterface.BUTTON_NEGATIVE)?.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(popup()?.isShowing ?: true)

        ShadowDialog.reset()
        UpdateChecker.offerUpdate(activity, release(99))
        assertNull(popup())
    }

    @Test
    fun backButtonAlsoCountsAsLater() {
        val activity = screen()
        UpdateChecker.offerUpdate(activity, release(99))
        popup()?.cancel()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        ShadowDialog.reset()
        UpdateChecker.offerUpdate(activity, release(99))
        assertNull(popup())
    }

    @Test
    fun anOpenOrderBlocksABackgroundUpdate() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inUse = object : AutoUpdater.OrderScreen {
            override fun idleFor() = 0L
            override fun isInFront() = true
        }
        val update = File(context.filesDir, "updates/99999999.apk").apply { parentFile?.mkdirs(); writeText("x") }
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        AutoUpdater.screen = inUse
        AutoUpdater.runInBackground(context) {}
        AutoUpdater.screen = null
        assertTrue(update.exists())
        assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
        update.delete()
    }

    @Test
    fun printerSdkCrashIsReportedOnceADay() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val t0 = 1_800_000_000_000L
        assertTrue(CrashHandler.shouldReportSdkCrash(context, t0))
        assertFalse(CrashHandler.shouldReportSdkCrash(context, t0 + 60_000))
        assertTrue(CrashHandler.shouldReportSdkCrash(context, t0 + 25 * 60 * 60_000))
    }
}
