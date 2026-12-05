# JNI / Native llama.cpp
-keep class com.ortho.library.ai.model.LlamaEngine { *; }
-keepclassmembers class com.ortho.library.ai.model.LlamaEngine {
    native <methods>;
}

# Room database - keep entities and DAOs
-keep class com.ortho.library.ai.data.** { *; }
-keep class com.ortho.library.ai.model.ModelEntity { *; }

# Kotlinx Coroutines / Flow
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.coroutines.flow.** { *; }

# PDFBox Android
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**

# JSON parsing in AnswerComposer
-keep class org.json.** { *; }

# Keep annotations for KSP/Room
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao class *
-keep @androidx.room.Database class *

# Prevent obfuscation of serializable data classes
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}