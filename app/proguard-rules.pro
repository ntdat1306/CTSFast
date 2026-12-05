# Reflection targets (android.os.ServiceManager, com.android.internal.app.IVoiceInteractionManagerService
# and its Stub, method showSessionFromSession) are framework classes looked up by string name. They are
# not in our dex, so R8 cannot rename them and no keep rule is needed for them.

# HiddenApiBypass reads field offsets of its Helper mirror classes with Unsafe. Its AAR already ships
# "-keepclassmembers class org.lsposed.hiddenapibypass.Helper$* { *; }" (guarded by -if); this keeps the
# whole Helper family unconditionally as a belt-and-braces guard against R8 full-mode class merging.
-keep class org.lsposed.hiddenapibypass.Helper { *; }
-keep class org.lsposed.hiddenapibypass.Helper$* { *; }

# Keep readable names on the trigger path so `adb logcat` stack traces from the CTSFast tag can be
# read without the mapping file. These classes are tiny; obfuscating them saves nothing.
-keepnames class com.ctsfast.trigger.** { *; }
-keepnames class com.ctsfast.entry.** { *; }

# Do NOT strip android.util.Log: the README's latency workflow depends on CTSFast logs in release.

-repackageclasses
-allowaccessmodification

# ML Kit (screen translation) finds its components by the class names listed in the manifest and
# creates them by reflection. R8 full mode keeps those names but drops the no-argument constructors
# nothing in the code calls, so no component gets made and TextRecognition.getClient() crashes on a
# null (verified on the release build). Keep the constructors.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
