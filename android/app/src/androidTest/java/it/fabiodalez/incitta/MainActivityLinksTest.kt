package it.fabiodalez.incitta

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/*
 * Come il sistema consegna i link del sito a `MainActivity`, con gli stessi
 * intent che manda un browser. Si usano le pagine che diventano una scheda
 * dell'app (mappa, calendario): non chiedono niente al server per aprirsi.
 */
class MainActivityLinksTest {
    @get:Rule val localNetwork = LocalNetworkPermissionRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val tasks get() = context.getSystemService(ActivityManager::class.java).appTasks

    @Before @After fun close() {
        tasks.forEach { it.finishAndRemoveTask() }
        waitUntil("l'app si chiude") { resumed() == null }
    }

    private fun resumed(): MainActivity? {
        var found: MainActivity? = null
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull()
        }
        return found
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Non succede: $what")
            Thread.sleep(50)
        }
    }

    private fun model() = ViewModelProvider(checkNotNull(resumed()))[MainViewModel::class.java]
    private fun tab(): AppTab? = resumed()?.let { ViewModelProvider(it)[MainViewModel::class.java].state.value.tab }

    private fun tap(path: String) = context.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse("https://eventi.fabiodalez.it$path"))
            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    @Test fun anotherLinkOpensInTheSameScreen() {
        tap("/mappa")
        waitUntil("la mappa") { tab() == AppTab.MAP }
        val first = resumed()
        tap("/calendario")
        waitUntil("il calendario") { tab() == AppTab.CALENDAR }
        assertTrue("la schermata principale è una sola", first === resumed())
        assertEquals(1, tasks.single().taskInfo?.numActivities)
    }

    @Test fun theLinkTheAppStartedWithOpensAgain() {
        tap("/mappa")
        waitUntil("la mappa") { tab() == AppTab.MAP }
        val model = model()
        instrumentation.runOnMainSync { model.selectTab(AppTab.HOME) }
        tap("/mappa")
        waitUntil("di nuovo la mappa") { tab() == AppTab.MAP }
        assertEquals(1, tasks.single().taskInfo?.numActivities)
    }

    @Test fun aRotationDoesNotOpenTheLinkAgain() {
        tap("/mappa")
        waitUntil("la mappa") { tab() == AppTab.MAP }
        val model = model()
        val before = checkNotNull(resumed())
        instrumentation.runOnMainSync { model.selectTab(AppTab.HOME); before.recreate() }
        waitUntil("l'attività rinasce") { resumed().let { it != null && it !== before } }
        instrumentation.waitForIdleSync()
        assertNotSame(before, resumed())
        assertEquals(AppTab.HOME, tab())
    }
}
