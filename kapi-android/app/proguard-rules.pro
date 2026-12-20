# Preserve exception locations for diagnostics. Library consumer rules keep Room,
# WorkManager and kotlinx.serialization generated/reflection entry points.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
# ML Kit's registrars supply services through a runtime component container.
# Keep that registration graph intact in optimized builds; InputImage's logger
# otherwise receives a null SharedPrefManager even though debug OCR works.
-keep class com.google.mlkit.** { *; }
-keep class com.google.firebase.components.** { *; }
# Optional codecs in PDFBox/Commons Compress, unused by the text PDF and ZIP/XLS
# import paths. They were not bundled in the debug APK either; retain that support
# boundary rather than pulling extra native document codecs into the accounting app.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.github.luben.zstd.ZstdInputStream
-dontwarn org.tukaani.xz.MemoryLimitException
-dontwarn org.tukaani.xz.SingleXZInputStream
-dontwarn org.tukaani.xz.XZInputStream

# The signed instrumentation companion shares this public API with the app.
# Keep it available after R8 so AndroidJUnitRunner can start release checks.
-keep class androidx.tracing.Trace { *; }
# AndroidX Test's storage helper calls the Kotlin lazy facade from its own APK.
# Its inherited API is otherwise inlined away from the optimized app runtime.
-keep class kotlin.LazyKt** { *; }

# ONNX Runtime loads its Java bridge by JNI name.
-keep class ai.onnxruntime.** { *; }
