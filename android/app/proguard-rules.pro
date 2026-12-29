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

# Keep Google ML Kit Text Recognition, Document Scanner & Firebase ComponentRegistrar (loaded via reflection)
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_bundled_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
-keep class com.google.firebase.components.** { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# Keep CameraX providers & camera2 implementation (loaded via reflection / metadata)
-keep class androidx.camera.camera2.** { *; }
-keep class androidx.camera.core.** { *; }
-keep class androidx.camera.lifecycle.** { *; }
-keep class androidx.camera.view.** { *; }
-keep class * implements androidx.camera.core.CameraXConfig$Provider { *; }

# Keep ONNX Runtime Android JNI classes for on-device Deep Learning document corner detection
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
