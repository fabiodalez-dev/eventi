package it.fabiodalez.incitta.calendar

import android.Manifest
import android.content.*
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import it.fabiodalez.incitta.appContainer
import it.fabiodalez.incitta.data.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*

class NativeCalendarTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    /* La sessione si scrive passando dal contenitore dell'app: è lì che il codice in prova la legge (in memoria), non più dal disco a ogni chiamata. */
    private val sessions = context.appContainer.sessions
    private val session = Session("calendar-test-token", User(160, "Test", "calendar@example.test"), "2099-12-01T00:00:00Z")
    private fun entry(title: String = "Concerto") = CalendarEntry(7, title, "Descrizione", "Teatro", 1800000000000, 1800003600000, false, "Europe/Rome", "scheduled", "https://example.test/eventi/concerto")
    private fun eventRows(): List<Pair<Long, String>> {
        val rows = mutableListOf<Pair<Long,String>>()
        context.contentResolver.query(CalendarContract.Events.CONTENT_URI, arrayOf("_id", "title"), "_sync_id = ?", arrayOf("7"), null)?.use {
            while (it.moveToNext()) rows += it.getLong(0) to it.getString(1)
        }
        return rows
    }
    @Before fun before() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.grantRuntimePermission(context.packageName, Manifest.permission.READ_CALENDAR)
        automation.grantRuntimePermission(context.packageName, Manifest.permission.WRITE_CALENDAR)
        /* I test precedenti girano nello stesso processo: un lavoro pianificato, un `onResume` arrivato tardi
           o un 401 dell'API su una sessione finta chiudono la sessione e scollegano il calendario a metà prova.
           Prima di partire si fermano i lavori e si lascia finire quello che è già in corso. */
        context.getSystemService(android.app.job.JobScheduler::class.java).cancelAll()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(2_000)
        NativeCalendar.disconnect(context); sessions.accept(session)
    }
    @After fun after() { sessions.close() }

    @Test fun updatesWithoutDuplicatesAndRemovesWithdrawnDates() = runBlocking {
        NativeCalendar.sync(context, "days=30") { token, _ -> assertEquals(session.token, token); CalendarExport(listOf(entry()), "") }
        val first = eventRows().single()
        NativeCalendar.sync(context, null) { _, _ -> CalendarExport(listOf(entry("Titolo aggiornato")), "") }
        assertEquals(listOf(first.first to "Titolo aggiornato"), eventRows())
        NativeCalendar.sync(context, null) { _, _ -> CalendarExport(emptyList(), "") }
        assertTrue(eventRows().isEmpty())
    }

    @Test fun openingCalendarTargetsADayWithImportedEvents() = runBlocking {
        NativeCalendar.sync(context, "days=30") { _, _ -> CalendarExport(listOf(entry()), "") }
        var opened: Intent? = null
        val capture = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) { opened = intent }
        }
        NativeCalendar.open(capture)
        assertEquals(Intent.ACTION_VIEW, opened?.action)
        assertEquals(entry().start.toString(), opened?.data?.lastPathSegment)
    }

    @Test fun logoutAndAccountSwitchRemoveOwnedCalendar() = runBlocking {
        NativeCalendar.sync(context, "days=7") { _, _ -> CalendarExport(listOf(entry()), "") }
        sessions.accept(session.copy(user = User(161, "Altro", "altro@example.test")))
        assertFalse(NativeCalendar.enabled(context))
        assertTrue(eventRows().isEmpty())
        sessions.accept(session)
        NativeCalendar.sync(context, "days=7") { _, _ -> CalendarExport(listOf(entry()), "") }
        sessions.close()
        assertFalse(NativeCalendar.enabled(context))
        assertTrue(eventRows().isEmpty())
    }

    @Test fun guestAndChangedSessionCannotImportEvenAfterAnInFlightRequest() = runBlocking {
        sessions.close()
        var requested = false
        assertTrue(runCatching { NativeCalendar.sync(context, "days=30") { _, _ -> requested = true; CalendarExport(listOf(entry()), "") } }.isFailure)
        assertFalse(requested)
        sessions.accept(session)
        assertTrue(runCatching { NativeCalendar.sync(context, "days=30") { _, _ -> sessions.close(); CalendarExport(listOf(entry()), "") } }.isFailure)
        assertTrue(eventRows().isEmpty())
    }

    @Test fun disconnectNeverDeletesOtherCalendars() = runBlocking {
        val foreign = CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter("account_name", "calendar-isolation-test")
            .appendQueryParameter("account_type", CalendarContract.ACCOUNT_TYPE_LOCAL).build()
        val created = requireNotNull(context.contentResolver.insert(foreign, ContentValues().apply {
            put("account_name", "calendar-isolation-test"); put("account_type", CalendarContract.ACCOUNT_TYPE_LOCAL)
            put("name", "Foreign test"); put("calendar_displayName", "Foreign test")
            put("ownerAccount", "calendar-isolation-test"); put("calendar_access_level", 700)
        }))
        try {
            NativeCalendar.sync(context, "days=30") { _, _ -> CalendarExport(listOf(entry()), "") }
            NativeCalendar.disconnect(context)
            context.contentResolver.query(created, arrayOf("_id"), null, null, null)!!.use { assertTrue(it.moveToFirst()) }
        } finally {
            context.contentResolver.delete(foreign, "_id = ?", arrayOf(ContentUris.parseId(created).toString()))
        }
    }
}
