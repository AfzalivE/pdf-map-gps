# ProGuard rules for PDF Map GPS
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.pdfmapgps.model.**$$serializer { *; }
-keepclassmembers class com.pdfmapgps.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.pdfmapgps.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
