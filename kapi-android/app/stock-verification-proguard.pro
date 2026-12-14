# Only the isolated .stockverify package uses this configuration.
# Instrumentation is a separately compiled APK, so its public call boundary
# must remain present. Bodies and names still undergo release optimization.
-keep,allowoptimization,allowobfuscation class kapi.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.serialization.** { *; }
# AndroidX UI-test code runs from a separate APK and calls library APIs not
# referenced by the app itself (Compose test policies and collection factories).
# Preserve that external API boundary only in the isolated verification app.
-keep class androidx.** { *; }
