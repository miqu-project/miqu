# Keep Miqu Services AIDL stubs & client wrappers
-keep class com.miqu.android.services.aidl.** { *; }
-keep class com.miqu.android.services.client.** { *; }
-keep class com.miqu.android.services.MiquContracts { *; }

# Keep Parcelable / Gson-serialized models
-keep class com.miqu.android.thalamus.assistant.model.** { *; }
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}
-keep class com.google.gson.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
