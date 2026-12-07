package it.fabiodalez.incitta

/** Che cosa ha aperto il link: decide quale «indietro» chiude la visita. */
enum class LinkScreen { DETAIL, POLL, COLLECTION }

enum class LinkPhase {
    /** Nessun link sopra l'app, o si è andati altrove. */
    NONE,

    /** Davanti c'è quello che ha aperto il link. */
    OVER,

    /** «Indietro» dalla schermata del link: torna quello che c'era prima. */
    RETURNED,

    /** Il link ha portato a una scheda dell'app: niente a cui tornare. */
    TAB,
}

/**
 * Un link del sito aperto con l'app già in uso.
 *
 * La schermata principale è una sola (`singleTask`), quindi il link arriva
 * dove si stava lavorando: magari la gestione, con un evento scritto a metà.
 * Quello che ha aperto va davanti, e «indietro» deve ritrovare il resto
 * com'era. Qui si tiene il conto di quando la visita comincia e finisce; le
 * aree aperte le mette da parte `InCittaApp`, che è chi le tiene.
 *
 * [opening] cambia a ogni link, anche uguale al precedente: è il segnale per
 * chiudere quello che nel frattempo si fosse messo davanti.
 */
data class LinkVisit(
    val phase: LinkPhase = LinkPhase.NONE,
    val opening: Int = 0,
    val screen: LinkScreen = LinkScreen.DETAIL,
    /** Quante schede c'erano sotto quella del link: con una di più si è ancora dentro la visita. */
    val depth: Int = 0,
) {
    fun over(screen: LinkScreen, depth: Int) = LinkVisit(LinkPhase.OVER, opening + 1, screen, depth)

    /** Un secondo link durante la visita si aggiunge sopra: si torna a prima del primo. */
    fun joined(screen: LinkScreen, depth: Int) = if (phase == LinkPhase.OVER) copy(opening = opening + 1) else over(screen, depth)

    fun closed(closing: LinkScreen, depth: Int = 0) =
        if (phase == LinkPhase.OVER && screen == closing && depth <= this.depth) copy(phase = LinkPhase.RETURNED) else this

    fun left() = if (phase == LinkPhase.OVER) copy(phase = LinkPhase.NONE) else this

    fun tab() = LinkVisit(LinkPhase.TAB, opening + 1)
}
