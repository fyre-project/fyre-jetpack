# Fyre Jetpack Compose R8 / ProGuard Consumer Rules
#
# 1. Preserve JNI callback interfaces and NativeCraneMock entry points invoked from libcrane_mock.
-keep class dev.fyre.bridge.NativeCraneMock {
    native <methods>;
}
-keep interface dev.fyre.bridge.Native*Callback {
    *;
}
-keepclassmembers class * implements dev.fyre.bridge.NativeEventCallback {
    public void onEvent(int, long, byte[]);
}
-keepclassmembers class * implements dev.fyre.bridge.NativeDynamicRouteCallback {
    public byte[] handle(java.lang.String, java.lang.String, byte[]);
}
-keepclassmembers class * implements dev.fyre.bridge.NativeSupportsProbeCallback {
    public boolean probe(java.lang.String);
}
-keepclassmembers class * implements dev.fyre.bridge.NativeInputHookCallback {
    public void onInput(long, byte[]);
}
-keepclassmembers class * implements dev.fyre.bridge.NativeDialogHookCallback {
    public void onDialog(long, byte[]);
}
-keepclassmembers class * implements dev.fyre.bridge.NativeProfileHookCallback {
    public void onProfile(byte[]);
}
-keepclassmembers class * implements dev.fyre.bridge.NativeCapabilityHookCallback {
    public byte[] invoke(java.lang.String, java.lang.String, byte[]);
}
-keepclassmembers class * implements dev.fyre.bridge.NativeFunctionHookCallback {
    public byte[] invoke(long, long, java.lang.String, byte[]);
}

# 2. Strip verbose Android diagnostic Logcat printing and DevTools hooks in Release builds.
# Note: @Composable overlays (FyreDiagnosticsOverlay / FyreNodeHighlightOverlay) are gated cleanly
# at runtime via `BuildConfig.DEBUG` rather than `-assumenosideeffects`, which is unsafe on
# @Composable methods because stripping them corrupts Compose's Composer slot table.
-assumenosideeffects class dev.fyre.jetpack.core.FyreDiagnostics {
    private static void logToAndroid(...);
}
-assumenosideeffects class dev.fyre.jetpack.core.FyreEngine {
    public java.lang.Object startDevTools(...);
    public void stopDevTools(...);
}
