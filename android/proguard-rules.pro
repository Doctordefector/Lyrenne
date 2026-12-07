# R8 for release builds. Without it Compose runs unoptimised and the app feels sluggish next to
# apps that ship minified (MetroList does). Shrinking and optimising only: names are kept so
# crash stack traces read as they do today and builds stay reproducible.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,RuntimeVisibleAnnotations,AnnotationDefault,*Annotation*,Signature,InnerClasses,EnclosingMethod

## Loaded by name (GlyphShow.start), only present when the Glyph SDK was fetched
-keep class com.lyrenne.android.glyph.NothingGlyphLights { <init>(android.content.Context); }
-keep class com.nothing.ketchum.** { *; }
-dontwarn com.nothing.ketchum.**

## Lyricon talks to SystemUI over a binder; its models cross that boundary
-keep class io.github.proify.lyricon.** { *; }
-dontwarn io.github.proify.lyricon.**

## kotlinx.serialization (innertube models, downloads)
-if @kotlinx.serialization.Serializable class **
-keepclasseswithmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclasseswithmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclasseswithmembers class <1> {
    public static <1> INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

## Ktor picks engines and plugins through ServiceLoader and reflection
-keep class io.ktor.** { *; }
-dontwarn io.ktor.**

## NewPipeExtractor deobfuscates stream URLs with Rhino, which is all reflection
-keep class org.schabi.newpipe.extractor.services.youtube.protos.** { *; }
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**
-dontwarn com.google.re2j.**

## Optional TLS and logging backends OkHttp and Ktor probe for
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.slf4j.**
-dontwarn javax.servlet.**

## Brotli decoder
-keep class org.brotli.dec.** { *; }

## Coroutines: drop debug-only paths
-assumenosideeffects class kotlinx.coroutines.DebugKt {
    boolean getASSERTIONS_ENABLED() return false;
    boolean getDEBUG() return false;
    boolean getRECOVER_STACK_TRACES() return false;
}
