package it.fabiodalez.incitta.community

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.fabiodalez.incitta.community.WhatsappSender.Creator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A PendingIntent made here has this app as its creator: the system says so, the test cannot choose. That proves the
 * reading of `_ci_` on a real device, and that a creator other than WhatsApp is refused; the WhatsApp packages
 * themselves are decided in the JVM `WhatsappSenderTest`, since only WhatsApp can create a PendingIntent of its own.
 */
@RunWith(AndroidJUnit4::class)
class WhatsappSenderIntentTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun theCreatorOfARealPendingIntentIsReadThroughTheParcel() {
        val intent = throughParcel(Intent(WhatsappAutofill.ACTION).putExtra(WhatsappSender.EXTRA_CREATOR, ownPendingIntent(context)))
        assertEquals(Creator.Package(context.packageName), WhatsappSender.read(intent))
    }

    @Test fun aPendingIntentCreatedByThisAppIsNotWhatsapp() {
        val creator = WhatsappSender.read(throughParcel(Intent(WhatsappAutofill.ACTION).putExtra(WhatsappSender.EXTRA_CREATOR, ownPendingIntent(context))))
        assertFalse(WhatsappSender.trusted(creator))
        assertFalse(WhatsappSender.accepts(creator))
    }

    @Test fun anIntentWithoutCiReadsAsMissing() {
        assertEquals(Creator.Missing, WhatsappSender.read(throughParcel(Intent(WhatsappAutofill.ACTION).putExtra("request_id", "x"))))
    }

    @Test fun somethingElseUnderCiReadsAsWrongType() {
        val wrong = listOf(
            Intent(WhatsappAutofill.ACTION).putExtra(WhatsappSender.EXTRA_CREATOR, "com.whatsapp"),
            Intent(WhatsappAutofill.ACTION).putExtra(WhatsappSender.EXTRA_CREATOR, Intent().setPackage("com.whatsapp")),
            Intent(WhatsappAutofill.ACTION).putExtra(WhatsappSender.EXTRA_CREATOR, Bundle().apply { putString("creatorPackage", "com.whatsapp") }),
            Intent(WhatsappAutofill.ACTION).putExtra(WhatsappSender.EXTRA_CREATOR, null as String?),
        )
        wrong.forEach { assertEquals(Creator.WrongType, WhatsappSender.read(throughParcel(it))) }
    }
}

/** A PendingIntent whose creator, recorded by the system, is this app. */
internal fun ownPendingIntent(context: Context): PendingIntent =
    PendingIntent.getBroadcast(context, 0, Intent("it.fabiodalez.incitta.test.CREATOR").setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)

/** Writes the intent to a Parcel and reads it back, as it arrives from another app through Binder. */
internal fun throughParcel(intent: Intent): Intent {
    val parcel = Parcel.obtain()
    return try {
        intent.writeToParcel(parcel, 0)
        parcel.setDataPosition(0)
        Intent.CREATOR.createFromParcel(parcel)
    } finally {
        parcel.recycle()
    }
}
