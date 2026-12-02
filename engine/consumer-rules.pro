# Keep rules for the native engine bridge, applied to any app that shrinks this library.
#
# libcombray_engine.so (native/src/jni_api.rs) finds NativeEngine's native methods by their
# JNI symbol names (Java_ch_lkmc_combray_engine_NativeEngine_<method>), so the class and those
# methods keep their names. It also calls back into Kotlin by name and signature:
# EngineListener.onEngineEvent(String), on whatever object Kotlin passed to start().

-keep class ch.lkmc.combray.engine.NativeEngine {
    native <methods>;
}

-keep interface ch.lkmc.combray.engine.NativeEngine$EngineListener {
    void onEngineEvent(java.lang.String);
}

-keepclassmembers class * implements ch.lkmc.combray.engine.NativeEngine$EngineListener {
    void onEngineEvent(java.lang.String);
}
