# ProGuard rules for SanyingMrtLive
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class tw.sanying.mrt.data.tdx.**$$serializer { *; }
-keepclassmembers class tw.sanying.mrt.data.tdx.** {
    *** Companion;
}
