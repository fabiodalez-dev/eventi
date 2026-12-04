package it.fabiodalez.incitta

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationSmokeTest {
    /* Prima di aprire l'attività: con targetSdk 37 e l'API su 10.0.2.2 serve ACCESS_LOCAL_NETWORK. */
    @get:Rule(order = 0) val localNetwork = LocalNetworkPermissionRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    private fun dismissConsent() {
        compose.waitForIdle()
        if (compose.onAllNodesWithText("RIFIUTA").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("RIFIUTA").performClick()
        }
    }

    private fun revealNavigation() {
        // Do not swipe the short loading skeleton before the event feed arrives.
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Esplora", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("Salvati") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun guestSavedOpensProfileLogin() {
        dismissConsent()
        revealNavigation()
        compose.onNode(hasContentDescription("Salvati") and hasClickAction()).performClick()
        compose.onNodeWithText("EMAIL").assertExists()
        compose.onNodeWithText("REGISTRATI").assertExists()
        compose.onNodeWithText(compose.activity.getString(R.string.calendar_export_saved)).assertDoesNotExist()
    }

    @Test fun homeBannerOpensCalendarConfiguration() {
        dismissConsent()
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(compose.activity.getString(R.string.calendar_banner_title)))
        compose.onNodeWithText(compose.activity.getString(R.string.calendar_customize)).performScrollTo().assertIsDisplayed().performClick()
        // Calendar configuration is a lazy item below the month header.
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(compose.activity.getString(R.string.google_calendar_help)))
        compose.onNodeWithText(compose.activity.getString(R.string.google_calendar_help)).assertIsDisplayed()
    }

    @Test fun liveSearchAndMapKeepBottomNavigationAvailable() {
        compose.waitForIdle()
        if (compose.onAllNodesWithText("RIFIUTA").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("RIFIUTA").performClick()
        }
        revealNavigation()
        compose.onNode(hasContentDescription("Cerca") and hasClickAction()).performClick()
        compose.onNodeWithText("EVENTO, LUOGO, CATEGORIA").performTextInput("teatro")
        compose.onNodeWithText(compose.activity.getString(R.string.search_live_help)).assertExists()
        // The app intentionally hides bottom navigation while the IME is open.
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("Mappa") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasContentDescription("Mappa") and hasClickAction()).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.map_filters_open)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.map_filters_close)).assertExists()
        compose.onNode(hasContentDescription("Cerca") and hasClickAction()).assertExists()
    }
}
