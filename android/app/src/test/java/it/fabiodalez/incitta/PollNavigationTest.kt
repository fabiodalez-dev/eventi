package it.fabiodalez.incitta

import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.POLL_TOKEN
import it.fabiodalez.incitta.data.authJson
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.ui.ScreenViewModelTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/* Dove sta un sondaggio rispetto alle schede: sopra quella da cui si è aperto, sotto quelle aperte dopo. */
@OptIn(ExperimentalCoroutinesApi::class)
class PollNavigationTest : ScreenViewModelTest() {
    private fun FakePhone.knows(vararg slugs: String) = slugs.forEachIndexed { index, slug ->
        server.on("GET", "events/$slug") { ok("""{"id":${index + 1},"slug":"$slug","title":"$slug"}""") }
    }

    @Test fun anEventOpenedFromThePollGoesOverItAndBackReturnsToThePoll() = screen {
        val phone = phone().apply { knows("amleto") }
        val model = phone.viewModel().kept(); advanceUntilIdle()

        model.openPoll(POLL_TOKEN)
        assertEquals(POLL_TOKEN, model.state.value.visiblePoll)
        model.openPollEvent("amleto"); advanceUntilIdle()
        assertEquals("amleto", model.state.value.selected?.slug)
        assertNull(model.state.value.visiblePoll)
        model.goBack()
        assertEquals(POLL_TOKEN, model.state.value.visiblePoll)
        model.closePoll()
        assertNull(model.state.value.poll)
    }

    @Test fun aPollCreatedFromAnEventClosesBackOnThatEvent() = screen {
        val phone = phone().apply { knows("amleto") }
        val model = phone.viewModel().kept(); advanceUntilIdle()
        model.openSlug("amleto"); advanceUntilIdle()

        model.openPoll(POLL_TOKEN)
        assertEquals(POLL_TOKEN, model.state.value.visiblePoll)
        model.openPollEvent("amleto"); advanceUntilIdle()
        assertNull(model.state.value.visiblePoll)
        assertEquals("amleto", model.state.value.selected?.slug)
        assertEquals("la scheda non si ricarica", 1, phone.server.seen("GET", "events/amleto").size)
    }

    @Test fun aGuestFindsThePollAgainAfterSigningIn() = screen {
        val phone = phone(signedIn = false)
        phone.server.on("POST", "auth/login") { ok(authJson("gettone-di-marta", 7, "marta@esempio.it")) }
        val model = phone.viewModel().kept(); advanceUntilIdle()

        model.openPoll(POLL_TOKEN)
        model.loginForPoll(POLL_TOKEN)
        assertEquals(AppTab.ACCOUNT, model.state.value.tab)
        assertNull(model.state.value.visiblePoll)
        model.login("marta@esempio.it", "segreta"); advanceUntilIdle()
        assertEquals(POLL_TOKEN, model.state.value.visiblePoll)
    }

    @Test fun goingElsewhereForgetsThePollAndAnInventedTokenOpensNothing() = screen {
        val phone = phone(signedIn = false)
        phone.server.on("POST", "auth/login") { ok(authJson("gettone-di-marta", 7, "marta@esempio.it")) }
        val model = phone.viewModel().kept(); advanceUntilIdle()

        model.openPoll("inventato")
        assertNull(model.state.value.poll)
        model.openPoll(POLL_TOKEN)
        model.loginForPoll(POLL_TOKEN)
        model.selectTab(AppTab.HOME)
        model.selectTab(AppTab.ACCOUNT)
        model.login("marta@esempio.it", "segreta"); advanceUntilIdle()
        assertNull(model.state.value.poll)
    }
}
