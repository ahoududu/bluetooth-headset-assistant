# Keep Kotlin Serialization runtime, serializers, and @Serializable models/enums
-keepattributes *Annotation*,InnerClasses,Signature,EnclosingMethod
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keepclasseswithmembers class com.bha.assistant.data.model.** {
    public *;
    synthetic *;
}
-keep class com.bha.assistant.data.model.** { *; }
-keepclassmembers enum com.bha.assistant.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep reflection targets for A2DP hidden/system APIs and AudioFlinger ServiceManager
-dontwarn android.os.ServiceManager
-dontwarn android.bluetooth.**
-keepclassmembers class android.bluetooth.BluetoothA2dp { *; }
-keepclassmembers class android.bluetooth.BluetoothCodecConfig { *; }
-keepclassmembers class android.bluetooth.BluetoothCodecConfig$Builder { *; }
-keepclassmembers class android.bluetooth.BluetoothDevice { *; }
-keepclassmembers class android.os.ServiceManager { *; }

# Keep Manifest-registered entry points, services, receivers, and AppWidgets
-keep class com.bha.assistant.BluetoothHeadsetAssistantApp { *; }
-keep class com.bha.assistant.MainActivity { *; }
-keep class com.bha.assistant.service.** { *; }
-keep class com.bha.assistant.receiver.** { *; }
-keep class com.bha.assistant.widget.** { *; }
