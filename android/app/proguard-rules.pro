# Keep Kotlinx Serialization models for Gemini API & local chat history
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.scanai.app.data.model.**$$serializer { *; }
-keepclassmembers class com.scanai.app.data.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.scanai.app.data.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.scanai.app.data.model.** { *; }
