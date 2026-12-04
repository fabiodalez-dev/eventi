package it.fabiodalez.incitta.community

import it.fabiodalez.incitta.community.WhatsappSender.Creator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decision on what `_ci_` carried; how a real intent becomes a [Creator] is in the instrumented `WhatsappSenderIntentTest`. */
class WhatsappSenderTest {
    @Test fun whatsappAndWhatsappBusinessAreTrusted() {
        assertTrue(WhatsappSender.trusted("com.whatsapp"))
        assertTrue(WhatsappSender.trusted("com.whatsapp.w4b"))
        assertTrue(WhatsappSender.trusted(Creator.Package("com.whatsapp")))
        assertTrue(WhatsappSender.trusted(Creator.Package("com.whatsapp.w4b")))
    }

    @Test fun missingEmptyOrLookalikeSendersAreNotTrusted() {
        assertFalse(WhatsappSender.trusted(null as String?))
        assertFalse(WhatsappSender.trusted(""))
        listOf("com.whatsapp.evil", "com.WhatsApp", "com.whatsapp ", "com.whatsapp.w4b.debug", "it.fabiodalez.incitta", "it.fabiodalez.incitta.debug").forEach {
            assertFalse(it, WhatsappSender.trusted(Creator.Package(it)))
        }
        assertFalse(WhatsappSender.trusted(Creator.Package(null)))
    }

    @Test fun anIntentWithoutCiOrWithSomethingElseUnderItIsNotTrusted() {
        assertFalse(WhatsappSender.trusted(Creator.Missing))
        assertFalse(WhatsappSender.trusted(Creator.WrongType))
    }

    @Test fun enforcingRejectsEverySenderButWhatsapp() {
        listOf(Creator.Missing, Creator.WrongType, Creator.Package(null), Creator.Package("com.whatsapp.evil"), Creator.Package("it.fabiodalez.incitta.debug")).forEach {
            assertFalse(it.toString(), WhatsappSender.accepts(it, enforce = true))
        }
        assertTrue(WhatsappSender.accepts(Creator.Package("com.whatsapp"), enforce = true))
        assertTrue(WhatsappSender.accepts(Creator.Package("com.whatsapp.w4b"), enforce = true))
    }

    @Test fun theDefaultIsTheEnforcedDecision() {
        assertFalse(WhatsappSender.accepts(Creator.Missing))
        assertFalse(WhatsappSender.accepts(Creator.WrongType))
        assertFalse(WhatsappSender.accepts(Creator.Package("com.whatsapp.evil")))
        assertTrue(WhatsappSender.accepts(Creator.Package("com.whatsapp")))
        assertTrue(WhatsappSender.accepts(Creator.Package("com.whatsapp.w4b")))
    }

    @Test fun logOnlyModeStillAcceptsUntrustedSenders() {
        assertTrue(WhatsappSender.accepts(Creator.Missing, enforce = false))
        assertTrue(WhatsappSender.accepts(Creator.Package("com.whatsapp.evil"), enforce = false))
    }

    @Test fun enforcementIsOn() {
        // Tripwire: turned on with issue #106. Turning it off again lets any app fill the form with a valid nonce and request id.
        assertTrue("the sender check is mandatory since issue #106", WhatsappSender.ENFORCE)
    }

    @Test fun theLogLineCarriesOnlyThePackageOrWhatWasWrong() {
        assertEquals("<none>", WhatsappSender.describe(Creator.Missing))
        assertEquals("<wrong type>", WhatsappSender.describe(Creator.WrongType))
        assertEquals("<unknown>", WhatsappSender.describe(Creator.Package(null)))
        assertEquals("com.whatsapp.evil", WhatsappSender.describe(Creator.Package("com.whatsapp.evil")))
    }
}
