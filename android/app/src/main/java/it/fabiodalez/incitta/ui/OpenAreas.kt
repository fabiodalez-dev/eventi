package it.fabiodalez.incitta.ui

import androidx.compose.runtime.saveable.Saver

/** Le aree che il guscio apre sopra le sue schede, fotografate tutte insieme per metterle da parte e ritrovarle. */
internal data class OpenAreas(
    val management: Boolean = false,
    val editorial: Boolean = false,
    val collections: Boolean = false,
    val tonight: Boolean = false,
    val organizer: String? = null,
    val community: String? = null,
    val carpool: String? = null,
) {
    val any: Boolean get() = this != OpenAreas()

    companion object {
        /* Le chiavi con cui il guscio conserva lo stato interno delle aree che hanno moduli. */
        const val MANAGEMENT = "management"
        const val EDITORIAL = "editorial"
        const val COMMUNITY = "community"
        const val CARPOOL = "carpool"

        /* Una lista vuota vuol dire «niente da parte». */
        val Saver: Saver<OpenAreas?, Any> = Saver(
            save = { areas ->
                if (areas == null) arrayListOf<Any?>()
                else arrayListOf(areas.management, areas.editorial, areas.collections, areas.tonight, areas.organizer, areas.community, areas.carpool)
            },
            restore = { saved ->
                (saved as? List<*>)?.takeIf { it.size == 7 }?.let {
                    OpenAreas(it[0] as Boolean, it[1] as Boolean, it[2] as Boolean, it[3] as Boolean, it[4] as String?, it[5] as String?, it[6] as String?)
                }
            },
        )
    }
}
