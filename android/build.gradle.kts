import java.util.Properties

// Lyrenne for Android. Its own app with its own UI: it shares only the UI-less vendored modules
// (innertube, lrclib, kugou, betterlyrics) and Lyrenne's own platform-free desktop code, never
// upstream's `app/`. See android/README.md for the plan and the hardware features.

import java.net.URI

plugins {
    id("com.android.application")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

val lyrenneAndroidVersion = "0.11.0"
val lyrenneAndroidVersionCode = 18

// The release key. Updates (Obtainium, the in-app updater) install only over an app signed with
// the same key, so every release must use this one; never generate a second. It lives outside
// the repo: ~/.lyrenne/android-release.properties (storeFile, storePassword, keyAlias,
// keyPassword), or LYRENNE_ANDROID_SIGNING pointing at such a file (CI). Without it a release
// build falls back to the debug key, fine for local testing, never for a published release.
val releaseSigning = (System.getenv("LYRENNE_ANDROID_SIGNING")?.let { file(it) }
    ?: file("${System.getProperty("user.home")}/.lyrenne/android-release.properties"))
    .takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

// Lyrenne's own desktop code that has no desktop dependency, shared file by file. A Sync task
// copies the listed files into build/ so the desktop sources stay where they are and the desktop
// build is untouched. The day this list grows past a handful, move them into a shared module.
val sharedDesktopSources = listOf(
    "com/lyrenne/desktop/lyrics/LyricsParser.kt",
    "com/lyrenne/desktop/lyrics/LyricsSource.kt",
    "com/lyrenne/desktop/lyrics/LyricsCache.kt",
    "com/lyrenne/desktop/lyrics/KoreanRomanizer.kt",
    "com/lyrenne/desktop/search/SearchRanking.kt",
)
val syncSharedSources = tasks.register<Sync>("syncSharedSources") {
    from(rootProject.file("desktop/src/main/kotlin")) { include(sharedDesktopSources) }
    into(layout.buildDirectory.dir("generated/shared/kotlin"))
}

// Nothing's Glyph SDK. Its license forbids redistributing the AAR, so it is never committed:
// `./gradlew :android:fetchGlyphSdk` downloads it from Nothing's own repo into android/libs/
// (gitignored). With it present the `nothing` source set (NothingGlyphLights) is compiled in;
// without it the app builds the same, minus the lights.
val glyphSdk = file("libs/glyph-matrix-sdk-2.0.aar")
val glyphSdkUrl = "https://raw.githubusercontent.com/Nothing-Developer-Programme/" +
    "Glyph-Developer-Kit/main/sdk/glyph-matrix-sdk-2.0.aar"
tasks.register("fetchGlyphSdk") {
    val target = glyphSdk
    val url = glyphSdkUrl
    outputs.file(target)
    doLast {
        target.parentFile.mkdirs()
        // URI rather than the script's uri(): the configuration cache cannot keep a reference to
        // the build script object (and bare `java.net` resolves to Gradle's java extension)
        URI(url).toURL().openStream().use { input -> target.outputStream().use { input.copyTo(it) } }
        println("Glyph SDK: ${target.length()} bytes")
    }
}

android {
    namespace = "com.lyrenne.android"
    // innertubex wants 37; targetSdk below is what changes how Android treats the app
    compileSdk = 37

    defaultConfig {
        applicationId = "com.lyrenne.android"
        // 26 keeps older handhelds (Retroid, Odin 1) in; java.time is native from here
        minSdk = 26
        targetSdk = 36
        versionCode = lyrenneAndroidVersionCode
        versionName = lyrenneAndroidVersion
    }

    signingConfigs {
        if (releaseSigning != null) create("release") {
            storeFile = file(releaseSigning.getProperty("storeFile"))
            storePassword = releaseSigning.getProperty("storePassword")
            keyAlias = releaseSigning.getProperty("keyAlias")
            keyPassword = releaseSigning.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // R8: unminified Compose is visibly slower (scrolling, opening screens). See proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseSigning != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            kotlin.directories += listOf(
                "${rootProject.rootDir}/innertube/src/main/kotlin",
                "${rootProject.rootDir}/lrclib/src/main/kotlin",
                "${rootProject.rootDir}/kugou/src/main/kotlin",
                "${rootProject.rootDir}/betterlyrics/src/main/kotlin",
                layout.buildDirectory.dir("generated/shared/kotlin").get().asFile.path,
            )
            if (glyphSdk.exists()) kotlin.directories += "src/nothing/kotlin"
        }
    }

    packaging {
        resources.excludes += listOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties")
    }
}

// The Glyph Toy (src/nothing) is a <service> the system binds by class name, so its manifest
// entry must exist only when its class does. A manifest placeholder could disable the entry, but
// it would still name a class that is missing from a no-AAR build, which lint reports as an
// error. Instead the entry lives in its own src/nothing/AndroidManifest.xml and is merged in,
// with the toy's preview drawable, only when the SDK is present: a build without the AAR has no
// trace of the toy, and the Glyph Button carousel never offers a toy that cannot draw.
androidComponents {
    onVariants { variant ->
        if (glyphSdk.exists()) {
            variant.sources.manifests.addStaticManifestFile("src/nothing/AndroidManifest.xml")
            variant.sources.res?.addStaticSourceDirectory("src/nothing/res")
        }
    }
}

kotlin {
    jvmToolchain(21)
}

tasks.matching { it.name.startsWith("compile") && it.name.contains("Kotlin") }.configureEach {
    dependsOn(syncSharedSources)
}

dependencies {
    // Compose
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.animation)
    implementation(libs.material3)
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation(libs.activity)
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.window:window:1.5.0")
    // Drag to reorder in the queue (Apache-2.0)
    implementation(libs.compose.reorderable)
    // 1.17 brings NotificationCompat.setRequestPromotedOngoing (Android 16 Live Updates)
    implementation("androidx.core:core-ktx:1.17.0")

    // Playback
    implementation(libs.media3)
    implementation(libs.media3.okhttp)
    implementation(libs.media3.session)
    implementation(libs.guava)
    implementation(libs.coroutines.guava)

    // Art
    implementation(libs.coil)
    implementation(libs.coil.network.okhttp)

    // What the vendored modules need
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.ktor.client.encoding)
    implementation(libs.brotli)
    implementation(libs.extractor) { exclude(group = "com.google.protobuf") }
    implementation(libs.timber)
    // Upstream's successor to innertube: everything read, edits, and streams first. Same version as the desktop
    implementation("com.github.MetrolistGroup.innertubex:innertubex:v0.14.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    if (glyphSdk.exists()) implementation(files(glyphSdk))
    // Lyricon: status-bar lyrics on rooted phones (LSPosed). Apache-2.0, ~80 KB, talks to the
    // module in SystemUI over a binder and does nothing where it is not installed. 0.1.70 is the
    // version its docs pin and the last one built against Kotlin 2.3 (0.1.85 wants 2.4).
    implementation("io.github.proify.lyricon:provider:0.1.70")

    coreLibraryDesugaring(libs.desugaring)
    testImplementation(libs.junit)
    testImplementation("io.ktor:ktor-client-mock:${libs.versions.ktor.get()}")
}

// GlyphEval over the big stem dataset runs songs in parallel (tools/glyph-eval); only then is
// the test heap raised, so ordinary test runs are unchanged
tasks.withType<Test>().configureEach {
    System.getenv("GLYPH_EVAL_HEAP")?.let { maxHeapSize = it }
}
