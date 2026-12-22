# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class br.com.riobusrj.** {
    *** Companion;
}
-keepclasseswithmembers class br.com.riobusrj.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# O WorkManager cria o banco Room por reflexao na inicializacao do app.
# R8 pode remover o construtor vazio de WorkDatabase_Impl no release.
-keepclassmembers class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# Remove logs em release (segurança: não vazar payloads/URLs no logcat)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}
