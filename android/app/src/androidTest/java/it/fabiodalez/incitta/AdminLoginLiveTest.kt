package it.fabiodalez.incitta

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Explicit opt-in smoke test, no credentials in source or test output. */
class AdminLoginLiveTest {
    /* Prima di aprire l'attività: con targetSdk 37 e l'API su 10.0.2.2 serve ACCESS_LOCAL_NETWORK. */
    @get:Rule(order = 0) val localNetwork = LocalNetworkPermissionRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Test fun administratorSignsInAndLoadsMap() {
        val args = InstrumentationRegistry.getArguments()
        val password = args.getString("adminLivePassword")
        assumeTrue(!password.isNullOrBlank())
        compose.waitForIdle()
        if (compose.onAllNodesWithText("RIFIUTA").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("RIFIUTA").performClick()
        compose.onNode(hasContentDescription("Profilo") and hasClickAction()).performClick()
        compose.onNodeWithText("EMAIL").performTextInput("admin@incitta.test")
        compose.onNodeWithText("PASSWORD").performTextInput(requireNotNull(password))
        compose.onAllNodes(hasText("ACCEDI") and hasClickAction()).onLast().performScrollTo().performClick()
        compose.waitUntil(30_000) { compose.onAllNodesWithText("Il mio profilo").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("admin@incitta.test").assertExists()
        compose.onNode(hasContentDescription("Mappa") and hasClickAction()).performClick()
        compose.onNodeWithText("OGGI").assertExists()
        compose.onNodeWithText("Errore interno del server.").assertDoesNotExist()
        compose.onNode(hasContentDescription("Profilo") and hasClickAction()).performClick()
        compose.onNodeWithText("Account e accesso").performScrollTo().performClick()
        compose.onNodeWithText("Esci da questo dispositivo").performScrollTo().performClick()
        compose.waitUntil(30_000) { compose.onAllNodesWithText("ENTRA IN CITTÀ").fetchSemanticsNodes().isNotEmpty() }
    }
}
