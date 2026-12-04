package it.fabiodalez.incitta

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Concede ACCESS_LOCAL_NETWORK prima del test, come farebbe GrantPermissionRule
 * (che sta in androidx.test:rules, una dipendenza che qui non serve: basta
 * UiAutomation, già usata per il calendario).
 *
 * Con targetSdk 37, su Android 17 senza questo permesso le richieste verso
 * 10.0.2.2 finiscono in un timeout; e se MainActivity si apre senza, la build
 * di debug chiede il permesso con un dialogo che coprirebbe la schermata in
 * prova. Va nelle classi che parlano con il server o aprono MainActivity, e
 * prima della regola di Compose (`order = 0`).
 *
 * Non fa niente sotto Android 17, dove il permesso non esiste, né se il
 * pacchetto in prova non lo dichiara: la release (`-PdeviceTests=true`) non lo
 * ha, e parla solo con il server di produzione.
 */
class LocalNetworkPermissionRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            grantLocalNetworkIfDeclared()
            base.evaluate()
        }
    }
}

internal fun grantLocalNetworkIfDeclared() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val target = instrumentation.targetContext
    val requested = target.packageManager
        .getPackageInfo(target.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        .requestedPermissions.orEmpty()
    if (Manifest.permission.ACCESS_LOCAL_NETWORK !in requested) return
    instrumentation.uiAutomation.grantRuntimePermission(target.packageName, Manifest.permission.ACCESS_LOCAL_NETWORK)
}
