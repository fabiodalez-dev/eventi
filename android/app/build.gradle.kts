plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

if (file("google-services.json").exists() || file("src/release/google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

android {
    val sideloadDebug = providers.gradleProperty("sideloadDebug").orNull == "true"
    val playStore = providers.gradleProperty("playStore").orNull == "true"
    // Exercise the registered Firebase package on an emulator without creating
    // a second Firebase app. Production release builds remain optimized.
    val deviceTests = providers.gradleProperty("deviceTests").orNull == "true"
    check(!playStore || !deviceTests) { "Play publishing cannot use instrumentation-test packaging" }
    testBuildType = if (deviceTests) "release" else "debug"
    namespace = "it.fabiodalez.incitta"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "it.fabiodalez.incitta"
        minSdk = 26
        targetSdk = 37
        versionCode = 65
        versionName = "1.37.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        buildConfigField(
            "String",
            "API_BASE_URL",
            "\"${providers.gradleProperty("apiBaseUrl").orElse("https://eventi.fabiodalez.it/api/v1/").get()}\"",
        )
    }

    if (playStore) {
        fun signingVariable(name: String): String = providers.environmentVariable(name).orNull
            ?.takeIf { it.isNotBlank() }
            ?: error("Missing Play signing environment variable: $name")
        signingConfigs.create("playUpload") {
            storeFile = file(signingVariable("INCITTA_UPLOAD_KEYSTORE"))
            storePassword = signingVariable("INCITTA_UPLOAD_PASSWORD")
            keyAlias = signingVariable("INCITTA_UPLOAD_ALIAS")
            keyPassword = signingVariable("INCITTA_UPLOAD_PASSWORD")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = if (sideloadDebug) "" else ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = !deviceTests
            isShrinkResources = !deviceTests
            // Preserve sideload updates; Play bundles use a separate private key.
            signingConfig = signingConfigs.getByName(if (playStore) "playUpload" else "debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    tasks.matching { it.name == "bundleRelease" }.configureEach {
        doFirst {
            check(playStore) { "Play bundle requires -PplayStore=true and private upload credentials" }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    /*
     * Il lint gira nelle PR (`lintDebug` nel job Android della CI).
     * - Un ERRORE ferma la build: è così che un `NewApi` (una chiamata che su
     *   Android 8–12 non esiste) non arriva più a un rilascio.
     * - Gli avvisi non la fermano (`warningsAsErrors = false`), ma quelli che
     *   c'erano il 2 dicembre 2026 stanno in `lint-baseline.xml`: nel referto
     *   compaiono solo gli avvisi NUOVI, invece di perdersi fra duecento.
     * La baseline si rigenera con `./gradlew updateLintBaseline`, e solo per
     * toglierne voci corrette: un avviso nuovo si corregge, non si aggiunge.
     */
    lint {
        abortOnError = true
        warningsAsErrors = false
        baseline = file("lint-baseline.xml")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging.resources.excludes += setOf(
        "/META-INF/{AL2.0,LGPL2.1}",
        "/META-INF/DEPENDENCIES",
    )
}

/*
 * Il carattere dei titoli è lo stesso del sito (resources/fonts/og-title.ttf):
 * lo copio fra le risorse generate come font/archivo_semibold.ttf. Da AGP 9 una
 * cartella generata non si aggiunge più al source set con un Provider: passa
 * dalla variant API, che collega da sola il task alla fusione delle risorse.
 */
abstract class GenerateArchivoFont : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val source: RegularFileProperty

    @get:OutputDirectory
    abstract val resDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val fontDir = resDir.get().asFile.resolve("font")
        fontDir.deleteRecursively()
        fontDir.mkdirs()
        source.get().asFile.copyTo(fontDir.resolve("archivo_semibold.ttf"))
    }
}

/*
 * Con targetSdk 37 Android 17 vuole il permesso di runtime ACCESS_LOCAL_NETWORK
 * per ogni connessione verso la rete locale. L'app pubblicata parla solo con
 * eventi.fabiodalez.it e non deve chiederlo: il permesso sta nel manifest di
 * src/debug, che serve solo a raggiungere il server sul Mac (10.0.2.2)
 * dall'emulatore. Questo controllo legge il manifest unito di ogni variante e
 * ferma la build se il permesso compare nella release (o sparisce dal debug).
 * `assembleRelease` e `bundleRelease` ne dipendono: un APK o un bundle di
 * rilascio con il permesso non si può costruire.
 */
abstract class VerifyLocalNetworkPermission : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:Input
    abstract val expected: Property<Boolean>

    @get:Input
    abstract val variantName: Property<String>

    @TaskAction
    fun verify() {
        val declared = LOCAL_NETWORK_PERMISSION_PATTERN.containsMatchIn(manifest.get().asFile.readText())
        val wanted = expected.get()
        check(declared == wanted) {
            if (wanted) "Il manifest unito di ${variantName.get()} non dichiara ACCESS_LOCAL_NETWORK: senza, l'emulatore non raggiunge 10.0.2.2 con targetSdk 37."
            else "Il manifest unito di ${variantName.get()} dichiara ACCESS_LOCAL_NETWORK: il permesso della rete locale va solo nel manifest di debug."
        }
        logger.lifecycle("ACCESS_LOCAL_NETWORK in ${variantName.get()}: ${if (declared) "dichiarato" else "assente"}, come previsto.")
    }

    private companion object {
        val LOCAL_NETWORK_PERMISSION_PATTERN = Regex("""android:name\s*=\s*"android\.permission\.ACCESS_LOCAL_NETWORK"""")
    }
}

androidComponents.onVariants { variant ->
    val variantTaskName = variant.name.replaceFirstChar(Char::uppercaseChar)
    val verifyLocalNetwork = tasks.register<VerifyLocalNetworkPermission>("verify${variantTaskName}LocalNetworkPermission") {
        manifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
        expected.set(variant.buildType == "debug")
        variantName.set(variant.name)
    }
    if (variant.buildType == "release") {
        tasks.matching { it.name == "assemble$variantTaskName" || it.name == "bundle$variantTaskName" }.configureEach {
            dependsOn(verifyLocalNetwork)
        }
    }

    val task = tasks.register<GenerateArchivoFont>("generate${variant.name.replaceFirstChar(Char::uppercaseChar)}ArchivoFont") {
        source.set(rootProject.layout.projectDirectory.file("../resources/fonts/og-title.ttf"))
    }
    variant.sources.res?.addGeneratedSourceDirectory(task, GenerateArchivoFont::resDir)
}

dependencies {
    implementation("com.whatsapp.otp:whatsapp-otp-android-sdk:1.0.0")
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-messaging")
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.12.3")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    /* Lo sblocco della redazione con il blocco del telefono (biometria o PIN,
       decisione 2 del piano della redazione). Chiede una FragmentActivity:
       per questo MainActivity lo è. */
    implementation("androidx.biometric:biometric:1.4.0")
    // Il widget della schermata iniziale: Compose per RemoteViews, niente XML a mano.
    implementation("androidx.glance:glance-appwidget:1.2.0")
    /* Dichiarato e non lasciato arrivare da Glance: il widget ci pianifica
       sopra il proprio giro di rete, e una dipendenza usata di proposito non
       deve sparire il giorno in cui Glance cambia le sue. */
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.glance:glance-material3:1.2.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    implementation("org.maplibre.gl:android-sdk-opengl:13.8.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
