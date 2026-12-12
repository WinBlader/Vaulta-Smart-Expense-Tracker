# ============================================================================
# ProGuard / R8 Optimization & Minimal Keep Rules for Vaulta (com.waleed.vaulta.android)
# Target: >25% DEX optimization & shrinking while preserving reflection entry points
# ============================================================================

# Preserve source file & line numbers for Play Console crash de-obfuscation
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Strip verbose debug logging in release builds to shrink DEX and reduce runtime overhead
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# --- Kotlin / Reflection / Annotations / Parcelables ---
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# --- Room Database (entities, DAOs, and Database subclass) ---
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.paging.**

# --- Dagger Hilt & EntryPoints ---
# Keep custom @EntryPoint interfaces used by NotificationListenerService, WorkManager & Home Widget
-keep interface com.waleed.vaulta.android.data.notification.VaultaNotificationListenerService$ListenerEntryPoint { *; }
-keep interface com.waleed.vaulta.android.data.sync.CloudSyncWorker$SyncWorkerEntryPoint { *; }
-keep interface com.waleed.vaulta.android.appwidget.VaultaHomeWidgetProvider$WidgetEntryPoint { *; }
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.waleed.vaulta.android.data.notification.VaultaNotificationListenerService
-keep public class * extends android.appwidget.AppWidgetProvider { *; }
-keep class com.waleed.vaulta.android.appwidget.VaultaHomeWidgetProvider { *; }

# --- Kotlinx Serialization & App DTOs ---
# Keep only @Serializable DTOs & Entities (not UI/ViewModel classes) so R8 optimizes remaining app code
-dontnote kotlinx.serialization.SerializationKt
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keep @kotlinx.serialization.Serializable class com.waleed.vaulta.android.data.model.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.waleed.vaulta.android.data.model.** {
    *** Companion;
    *;
}
-keepclassmembers class com.waleed.vaulta.android.data.model.**$Companion {
    public kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-dontwarn kotlinx.serialization.**

# --- Supabase / Ktor / OkHttp (allow R8 to strip unused Ktor engines/features) ---
-keepclassmembers class io.github.jan.supabase.** {
    @kotlinx.serialization.SerialName <fields>;
}
-dontwarn io.github.jan.supabase.**
-dontwarn io.ktor.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.slf4j.**
-dontwarn java.lang.invoke.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn javax.naming.**

# --- Google Credential Manager & Play Auth ---
-keep class androidx.credentials.playservices.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**
-dontwarn com.google.android.libraries.identity.googleid.**

# --- MPAndroidChart (only keep core LineChart components used by Vaulta) ---
-keep class com.github.mikephil.charting.charts.LineChart { *; }
-keep class com.github.mikephil.charting.components.** { *; }
-keep class com.github.mikephil.charting.data.LineDataSet { *; }
-keep class com.github.mikephil.charting.data.LineData { *; }
-keep class com.github.mikephil.charting.data.Entry { *; }
-keep class com.github.mikephil.charting.formatter.** { *; }
-dontwarn com.github.mikephil.charting.**
