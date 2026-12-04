# STOCKORA Release Minification / R8 Keep Rules

-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*

# Preserve @Keep annotated Firebase Firestore & domain data classes
-keep @androidx.annotation.Keep class * {
    *;
}
-keepclassmembers class com.example.domain.model.** {
    *;
}

# Preserve Jetpack Credential Manager & Google Identity Services reflection
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**
-dontwarn com.google.android.libraries.identity.googleid.**

# Preserve Firebase Firestore & Auth reflection/getters
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
    @com.google.firebase.firestore.DocumentId <fields>;
    @com.google.firebase.firestore.ServerTimestamp <fields>;
}
