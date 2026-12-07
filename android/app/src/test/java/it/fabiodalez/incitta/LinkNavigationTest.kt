package it.fabiodalez.incitta

import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.POLL_TOKEN
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.ui.ScreenViewModelTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/*
 * Un link del sito con l'app già aperta: quello che apre va davanti a tutto,
 * e «indietro» finisce la visita nel punto giusto, non un passo prima né uno
 * dopo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkNavigationTest : ScreenViewModelTest() {
    private fun FakePhone.knows(vararg slugs: String) = slugs.forEachIndexed { index, slug ->
        server.on("GET", "events/$slug") { ok("""{"id":${index + 1},"slug":"$slug","title":"$slug"}""") }
    }
    private val collection = "AbCdEfGhIjKlMnOpQrStUvWx"
    private val MainViewModel.visit get() = state.value.linkVisit
    private val MainViewModel.event get() = state.value.selected?.slug

    @Test fun backFromALinkEndsTheVisitOnlyOnItsOwnEvent() = screen {
        val model = phone().apply { knows("amleto", "otello", "macbeth") }.viewModel().kept(); advanceUntilIdle()
        model.openSlug("amleto"); advanceUntilIdle()
        assertEquals(LinkPhase.NONE, model.visit.phase)

        model.openSlug("otello", fromLink = true); advanceUntilIdle()
        assertEquals(LinkPhase.OVER, model.visit.phase)
        model.openSlug("macbeth"); advanceUntilIdle()
        model.goBack()
        assertEquals("otello", model.event)
        assertEquals("si è ancora dentro il link", LinkPhase.OVER, model.visit.phase)
        model.goBack()
        assertEquals("amleto", model.event)
        assertEquals(LinkPhase.RETURNED, model.visit.phase)
    }

    @Test fun backFromALinkOpenedOnAnEmptyAppEndsTheVisitToo() = screen {
        val model = phone().apply { knows("otello", "macbeth") }.viewModel().kept(); advanceUntilIdle()

        model.openSlug("otello", fromLink = true); advanceUntilIdle()
        model.openSlug("macbeth"); advanceUntilIdle()
        model.goBack()
        assertEquals("otello", model.event)
        assertEquals(LinkPhase.OVER, model.visit.phase)
        model.goBack()
        assertNull(model.event)
        assertEquals(LinkPhase.RETURNED, model.visit.phase)
    }

    @Test fun theSameLinkTwiceAsksForOneBackAndStillSignalsAnOpening() = screen {
        val model = phone().apply { knows("otello") }.viewModel().kept(); advanceUntilIdle()

        model.openSlug("otello", fromLink = true); advanceUntilIdle()
        val first = model.visit.opening
        model.openSlug("otello", fromLink = true); advanceUntilIdle()
        assertNotEquals("quello che si è messo davanti va chiuso", first, model.visit.opening)
        model.goBack()
        assertNull(model.event)
        assertEquals(LinkPhase.RETURNED, model.visit.phase)
    }

    @Test fun aSecondLinkGoesBackToTheFirstAndThenOut() = screen {
        val model = phone().apply { knows("otello", "macbeth") }.viewModel().kept(); advanceUntilIdle()

        model.openSlug("otello", fromLink = true); advanceUntilIdle()
        model.openSlug("macbeth", fromLink = true); advanceUntilIdle()
        model.goBack()
        assertEquals("otello", model.event)
        assertEquals(LinkPhase.OVER, model.visit.phase)
        model.goBack()
        assertEquals(LinkPhase.RETURNED, model.visit.phase)
    }

    @Test fun aLinkThatDoesNotOpenLeavesEverythingWhereItWas() = screen {
        val model = phone().apply { knows("amleto") }.viewModel().kept(); advanceUntilIdle()
        model.openSlug("amleto"); advanceUntilIdle()
        model.openSubmission()

        model.openSlug("sparito", fromLink = true); advanceUntilIdle()
        assertEquals("amleto", model.event)
        assertEquals(LinkPhase.NONE, model.visit.phase)
        assertEquals(true, model.state.value.submissionOpen)
    }

    @Test fun anEventLinkClosesTheProposalThatWouldHideIt() = screen {
        val model = phone().apply { knows("amleto") }.viewModel().kept(); advanceUntilIdle()
        model.openSlug("amleto"); advanceUntilIdle()
        model.openSubmission()

        model.openSlug("amleto", fromLink = true); advanceUntilIdle()
        assertFalse(model.state.value.submissionOpen)
    }

    @Test fun aPollLinkEndsWhenThePollCloses() = screen {
        val model = phone().apply { knows("amleto") }.viewModel().kept(); advanceUntilIdle()

        model.openPoll(POLL_TOKEN, fromLink = true)
        model.openPollEvent("amleto"); advanceUntilIdle()
        model.goBack()
        assertEquals(POLL_TOKEN, model.state.value.visiblePoll)
        assertEquals(LinkPhase.OVER, model.visit.phase)
        model.closePoll()
        assertEquals(LinkPhase.RETURNED, model.visit.phase)
    }

    @Test fun theLinkOfTheEventUnderAPollShowsTheEventAndBackStillEndsTheVisit() = screen {
        val model = phone().apply { knows("amleto") }.viewModel().kept(); advanceUntilIdle()
        model.openSlug("amleto"); advanceUntilIdle()
        model.openPoll(POLL_TOKEN, fromLink = true)

        model.openSlug("amleto", fromLink = true); advanceUntilIdle()
        assertNull(model.state.value.visiblePoll)
        assertEquals("amleto", model.event)
        model.goBack()
        assertEquals(LinkPhase.RETURNED, model.visit.phase)
    }

    @Test fun aSharedCollectionFromALinkIsNotHiddenByTheEventThatWasOpen() = screen {
        val model = phone().apply { knows("amleto") }.viewModel().kept(); advanceUntilIdle()
        model.openSlug("amleto"); advanceUntilIdle()

        model.openSharedCollection(collection, fromLink = true)
        assertNull(model.event)
        assertEquals(collection, model.state.value.sharedCollectionToken)
        model.closeSharedCollection()
        assertEquals(LinkPhase.RETURNED, model.visit.phase)
    }

    @Test fun goingElsewhereEndsTheVisitWithoutAReturn() = screen {
        val model = phone().apply { knows("otello") }.viewModel().kept(); advanceUntilIdle()

        model.openSlug("otello", fromLink = true); advanceUntilIdle()
        model.selectTab(AppTab.MAP)
        assertEquals(LinkPhase.NONE, model.visit.phase)
    }

    @Test fun aLinkToATabClosesWhatWasOverIt() = screen {
        val model = phone().apply { knows("amleto") }.viewModel().kept(); advanceUntilIdle()
        model.openSlug("amleto"); advanceUntilIdle()
        model.openPoll(POLL_TOKEN)

        model.openTabLink { model.selectTab(AppTab.MAP) }
        assertEquals(AppTab.MAP, model.state.value.tab)
        assertNull(model.event)
        assertNull(model.state.value.poll)
        assertEquals(LinkPhase.TAB, model.visit.phase)
    }
}
