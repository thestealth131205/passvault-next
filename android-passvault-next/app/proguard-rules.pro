# Argon2kt lädt native Bibliotheken über JNI — Klassennamen müssen erhalten bleiben.
-keep class com.lambdapioneer.argon2kt.** { *; }

# kotlinx.serialization generiert Serializer reflektiv referenziert über companion object.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class de.letheapp.passvaultnext.**$$serializer { *; }
-keepclassmembers class de.letheapp.passvaultnext.** {
    *** Companion;
}
-keepclasseswithmembers class de.letheapp.passvaultnext.** {
    kotlinx.serialization.KSerializer serializer(...);
}
