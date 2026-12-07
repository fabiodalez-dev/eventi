package it.fabiodalez.incitta.data

import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal const val POLL_TOKEN = "AbCdEfGhIjKlMnOpQrStUvWxYz012345"

internal fun pollJson(open: Boolean = true, owner: Boolean = false, mine: Boolean = false) = """{"token":"$POLL_TOKEN","url":"https://eventi.fabiodalez.it/sondaggi/$POLL_TOKEN",
    "note":"Chi viene?","closes_at":"2026-12-14T22:59:59+00:00","open":$open,"is_owner":$owner,"participants":${if (mine) 2 else 1},
    "event":{"title":"Amleto","slug":"amleto","venue":"Teatro Verdi","timezone":"Europe/Rome","poster":null},
    "options":[{"id":12,"occurrence_id":92,"starts_at":"2026-12-16T20:00:00+00:00","count":${if (mine) 2 else 1},"voters":["Anna"${if (mine) ",\"tu\"" else ""}],"mine":$mine},
    {"id":11,"occurrence_id":91,"starts_at":"2026-12-15T20:00:00+00:00","count":0,"voters":[],"mine":false}]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class PollsTest {
    private val main = StandardTestDispatcher()
    private val signed = Session("gettone", user(7, "marta@esempio.it"), null)

    @Test fun `only a poll address yields a token`() {
        assertEquals(POLL_TOKEN, PollsRoutes.tokenFrom(listOf("sondaggi", POLL_TOKEN)))
        for (path in listOf(listOf("sondaggi"), listOf("raccolte", POLL_TOKEN), listOf("sondaggi", "corto"), listOf("sondaggi", "../../me/saved"), listOf("sondaggi", POLL_TOKEN, "voti"), listOf("sondaggi", POLL_TOKEN + "A"))) {
            assertNull("$path", PollsRoutes.tokenFrom(path))
        }
    }

    @Test fun `the dates to propose are the first five still ahead`() {
        val now = Instant.parse("2026-12-10T12:00:00Z")
        fun date(id: Long, day: Int, status: String? = null) = Occurrence(occurrenceId = id, eventId = 1, eventSlug = "amleto", startsAt = "2026-12-%02dT20:00:00Z".format(day), title = "Amleto").let { if (status == null) it else it.copy(status = status) }
        val dates = listOf(date(1, 9), date(2, 11, "cancelled"), date(3, 12), date(4, 13), date(5, 14), date(6, 15), date(7, 16), date(8, 17))
        assertEquals(listOf(3L, 4L, 5L, 6L, 7L), PollRules.selectable(dates, now).map(Occurrence::occurrenceId))
    }

    @Test fun `the closing day goes from today to fourteen days from now`() {
        val today = LocalDate.parse("2026-12-10")
        assertTrue(PollRules.closingDayAllowed(today, today))
        assertTrue(PollRules.closingDayAllowed(today.plusDays(14), today))
        assertFalse(PollRules.closingDayAllowed(today.plusDays(15), today))
        assertFalse(PollRules.closingDayAllowed(today.minusDays(1), today))
    }

    @Test fun `creating sends the server fields and reads the poll back`() = runTest(main) {
        val phone = FakePhone(main, signed)
        phone.server.on("POST", "community/polls") { ok(pollJson(owner = true)) }

        val poll = PollsApi(phone.api, "gettone").create(listOf(91, 92), "  Chi viene? ", "2026-12-14")

        val call = phone.server.seen("POST", "community/polls").single()
        assertEquals("""{"dates":[91,92],"note":"Chi viene?","closes_at":"2026-12-14"}""", call.body)
        assertNotNull(call.request.header("Idempotency-Key"))
        assertEquals("gettone", call.token)
        assertTrue(poll.isOwner)
        assertFalse(poll.voted)
        assertEquals("Teatro Verdi", poll.event.venue)
        assertEquals(12L, poll.favourite?.id)
    }

    @Test fun `a vote is put or removed, never flipped, and leaving and closing have their own call`() = runTest(main) {
        val phone = FakePhone(main, signed)
        val base = "community/polls/$POLL_TOKEN"
        phone.server.on("PUT", "$base/votes/12") { ok(pollJson(mine = true)) }
        phone.server.on("DELETE", "$base/votes/12") { ok(pollJson()) }
        phone.server.on("DELETE", "$base/votes") { ok(pollJson()) }
        phone.server.on("POST", "$base/close") { ok(pollJson(open = false, owner = true)) }
        val api = PollsApi(phone.api, "gettone")

        assertTrue(api.vote(POLL_TOKEN, 12, true).voted)
        assertFalse(api.vote(POLL_TOKEN, 12, false).voted)
        assertFalse(api.leave(POLL_TOKEN).voted)
        assertFalse(api.close(POLL_TOKEN).open)
        assertEquals(listOf("PUT $base/votes/12", "DELETE $base/votes/12", "DELETE $base/votes", "POST $base/close"), phone.server.arrived.map(Arrived::toString))
    }

    @Test fun `an invented token never becomes a request`() {
        val phone = FakePhone(main, signed)
        assertThrows(IllegalArgumentException::class.java) { kotlinx.coroutines.runBlocking { PollsApi(phone.api, "gettone").show("../me/saved") } }
        assertTrue(phone.server.arrived.isEmpty())
    }
}
