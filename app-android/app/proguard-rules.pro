# ---- Regras de release (R8) ----
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, RuntimeVisibleAnnotations

# kotlinx.serialization: mantém serializers gerados (DTOs do Supabase e manifest dos downloads).
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class **$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.app.leitor.**$$serializer { *; }
-dontnote kotlinx.serialization.**

# Room / Hilt / WorkManager: usam código gerado e regras de consumidor das próprias bibliotecas.
# Workers são instanciados por nome pela HiltWorkerFactory.
-keep class * extends androidx.work.ListenableWorker { *; }

# Supabase-kt / Ktor / OkHttp: classes opcionais ausentes no Android.
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn javax.naming.**
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# commons-compress: codecs opcionais (xz, zstd, brotli, asm...) não usados — só ZIP/deflate.
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.apache.commons.compress.**

# MuPDF (JNI): classes acessadas pelo código nativo.
-keep class com.artifex.mupdf.fitz.** { *; }
# DjVuLibre (JNI chama read()/tell() de volta no Java).
-keep class com.github.axet.djvulibre.** { *; }
# junrar
-keep class com.github.junrar.** { *; }
-dontwarn com.github.junrar.**
-dontwarn org.slf4j.**
