package it.fabiodalez.incitta.community

import android.app.PendingIntent
import android.content.Intent
import androidx.core.content.IntentCompat

/**
 * Who sent the one-tap code. WhatsApp attaches a PendingIntent under [EXTRA_CREATOR]; its creatorPackage
 * is filled in by the system and a third app cannot forge it. Meta documents `_ci_` only on the outgoing request; the check on the
 * reply mirrors Meta's WhatsApp-OTP-Sample-App (`RequestIdUtil.validateAndClearRequestId`). A
 * PendingIntent can be relayed, so the request-id check that follows stays the real guard.
 *
 * Reading the intent ([read]) and deciding ([trusted], [accepts]) are kept apart: the decision is plain Kotlin and is
 * tested on the JVM for every case, the reading is tested on a device with a real PendingIntent (issue #106).
 */
internal object WhatsappSender {
    const val EXTRA_CREATOR = "_ci_"
    val TRUSTED = setOf("com.whatsapp", "com.whatsapp.w4b")

    /**
     * Mandatory since issue #106: a code from anyone but WhatsApp or WhatsApp Business never fills the form, and the
     * person types it by hand as with COPY_CODE. Setting it back to false makes the check log-only again.
     */
    const val ENFORCE = true

    /** What the intent carried under [EXTRA_CREATOR]. */
    sealed interface Creator {
        /** No `_ci_` at all. */
        data object Missing : Creator
        /** Something under `_ci_` that is not a PendingIntent, or extras that cannot be read. */
        data object WrongType : Creator
        /** A PendingIntent, with the package the system recorded as its creator. */
        data class Package(val name: String?) : Creator
    }

    fun read(intent: Intent): Creator = runCatching {
        if (!intent.hasExtra(EXTRA_CREATOR)) Creator.Missing
        else IntentCompat.getParcelableExtra(intent, EXTRA_CREATOR, PendingIntent::class.java)?.let { Creator.Package(it.creatorPackage) } ?: Creator.WrongType
    }.getOrDefault(Creator.WrongType)

    fun trusted(sender: String?): Boolean = sender in TRUSTED

    fun trusted(creator: Creator): Boolean = creator is Creator.Package && trusted(creator.name)

    fun accepts(creator: Creator, enforce: Boolean = ENFORCE): Boolean = trusted(creator) || !enforce

    /** For the log: the package name or what was wrong with `_ci_`; never anything from the message. */
    fun describe(creator: Creator): String = when (creator) {
        Creator.Missing -> "<none>"
        Creator.WrongType -> "<wrong type>"
        is Creator.Package -> creator.name ?: "<unknown>"
    }
}
