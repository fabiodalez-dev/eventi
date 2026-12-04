package it.fabiodalez.incitta.debug

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import it.fabiodalez.incitta.BuildConfig
import it.fabiodalez.incitta.MainActivity
import java.net.URI

/*
 * Solo nella build di debug (src/debug): la release non ha né questa classe
 * né il permesso, e lo controlla verifyReleaseLocalNetworkPermission.
 *
 * Con targetSdk 37, su Android 17 ogni connessione verso un indirizzo della
 * rete locale vuole ACCESS_LOCAL_NETWORK, un permesso di runtime del gruppo
 * «Dispositivi nelle vicinanze». Senza, la richiesta al server sul Mac
 * (10.0.2.2 dall'emulatore) non riceve risposta e finisce in un timeout,
 * senza un messaggio che spieghi perché. Qui lo chiedo una volta per
 * processo, quando MainActivity torna in primo piano e l'indirizzo dell'API è
 * sulla rete locale; con l'API di produzione non succede niente. Nei test
 * strumentati lo concede prima LocalNetworkPermissionRule, così il dialogo non
 * copre le schermate in prova.
 *
 * Un ContentProvider è il modo più piccolo per far partire codice all'avvio
 * dell'app senza che il codice di main sappia che esiste.
 */
class LocalNetworkPermissionRequester : ContentProvider() {
    override fun onCreate(): Boolean {
        val application = context?.applicationContext as? Application ?: return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return true
        if (!isLocalNetworkUrl(BuildConfig.API_BASE_URL)) return true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var asked = false

            override fun onActivityResumed(activity: Activity) {
                if (asked || activity !is MainActivity) return
                if (activity.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return
                asked = true
                activity.requestPermissions(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), REQUEST_CODE)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private companion object {
        /* Un codice qualunque sotto 2^16: nessuno in MainActivity aspetta questa risposta. */
        const val REQUEST_CODE = 0x4C4E
    }
}

/** Vero se l'URL punta a un host che Android 17 considera rete locale; il nome non si risolve, si guarda solo com'è scritto. */
internal fun isLocalNetworkUrl(url: String): Boolean =
    runCatching { URI(url).host }.getOrNull()?.let(::isLocalNetworkHost) ?: false

/**
 * Indirizzi privati IPv4 (10/8, 172.16/12, 192.168/16), link-local
 * (169.254/16, fe80::/10), IPv6 unique local (fc00::/7) e i nomi `.local` di
 * mDNS. Il loopback (127.0.0.1, ::1) resta fuori: è il telefono stesso.
 */
internal fun isLocalNetworkHost(host: String): Boolean {
    val name = host.trim().removePrefix("[").removeSuffix("]").lowercase()
    if (name.isEmpty()) return false
    if (name.endsWith(".local") || name.endsWith(".local.")) return true
    val octets = name.split('.')
    if (octets.size == 4 && octets.all { part -> part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) }) {
        val (a, b) = octets.take(2).map(String::toInt)
        if (octets.any { it.toInt() > 255 }) return false
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
    }
    if (':' in name) {
        val first = name.substringBefore(':').ifEmpty { return false }.padStart(4, '0').toIntOrNull(16) ?: return false
        return (first and 0xFE00) == 0xFC00 || (first and 0xFFC0) == 0xFE80
    }
    return false
}
