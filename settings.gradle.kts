@file:Suppress("UnstableApiUsage")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)

    repositories {
        google()
        mavenCentral()
        maven { setUrl("https://jitpack.io") }
        maven { setUrl("https://maven.aliyun.com/repository/public") }
    }
}

// F-Droid doesn't support foojay-resolver plugin
// plugins {
//     id("org.gradle.toolchains.foojay-resolver-convention") version("1.0.0")
// }

rootProject.name = "Lyrenne"

// Only :desktop is a Gradle project. The shared modules (innertube, lrclib, betterlyrics,
// kugou, lastfm, shazamkit) are Android libraries that a JVM target cannot consume as project
// dependencies, so desktop/build.gradle.kts pulls their sources in via kotlin.srcDir() instead.
// Including them here configured Android projects nothing built. :app, :kizzy and :simpmusic are
// Android-only and unused by the desktop port.
include(":desktop")

// Lyrenne for Android, opt-in: a local.properties naming an SDK (what Android Studio writes) or
// LYRENNE_ANDROID=1. Not ANDROID_HOME alone, because every GitHub runner sets that, and the
// desktop workflows must configure exactly as before.
val androidWanted = System.getenv("LYRENNE_ANDROID") == "1" ||
    file("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }
if (androidWanted) include(":android")

// Use a local copy of NewPipe Extractor by uncommenting the lines below.
// We assume, that Lyrenne and NewPipe Extractor have the same parent directory.
// If this is not the case, please change the path in includeBuild().
//
// For this to work you also need to change the implementation in innertube/build.gradle.kts
// to one which does not specify a version.
// From:
//      implementation(libs.newpipe.extractor)
// To:
//      implementation("com.github.teamnewpipe:NewPipeExtractor")
//includeBuild("../NewPipeExtractor") {
//    dependencySubstitution {
//        substitute(module("com.github.teamnewpipe:NewPipeExtractor")).using(project(":extractor"))
//    }
//}
