# AndroidX Test references these compile-time-only annotations.
# No app/runtime classes are suppressed; applies only to the instrumentation APK.
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.MustBeClosed
