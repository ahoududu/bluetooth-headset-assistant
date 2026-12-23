# Keep Kotlin Serialization runtime, serializers, and @Serializable models/enums
-keepattributes *Annotation*,InnerClasses,Signature,EnclosingMethod
-keepclasseswithmembers,includedescriptorclasses class com.bha.assistant.data.model.** {
    public *;
    synthetic *;
}
-keep,includedescriptorclasses @kotlinx.serialization.Serializable class com.bha.assistant.data.model.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.bha.assistant.data.model.** { *; }
-keepclasseswithmembers,includedescriptorclasses class com.bha.assistant.util.** {
    public *;
    synthetic *;
}
-keep,includedescriptorclasses @kotlinx.serialization.Serializable class com.bha.assistant.util.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.bha.assistant.util.** { *; }
-keepclassmembers enum com.bha.assistant.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# CompanionDeviceManager callback overrides on API 29..37
-keepclassmembers class * extends android.companion.CompanionDeviceManager$Callback {
    public void onAssociationPending(android.content.IntentSender);
    public void onAssociationCreated(android.companion.AssociationInfo);
    public void onDeviceFound(android.content.IntentSender);
    public void onFailure(java.lang.CharSequence);
}

# Suppress R8 missing-class warnings for hidden Android framework APIs accessed by reflection
-dontwarn android.os.ServiceManager
-dontwarn android.bluetooth.**

# Keep Manifest-registered Android components
-keep public class * extends android.app.Application
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.appwidget.AppWidgetProvider
