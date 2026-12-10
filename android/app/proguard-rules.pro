# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# --- Sniff ---
# Keep line numbers for crash reports from judges' devices.
-keepattributes SourceFile,LineNumberTable

# kotlinx.serialization ships consumer rules, but R8 full mode (default since AGP 8) has broken
# serializer lookup before. Belt and braces for every @Serializable class of the app: the backend
# DTOs in core.model and the stored JSON (history, watchlist). A missing serializer would only show
# in a minified release build, as a crash or an empty watchlist.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses,EnclosingMethod,Signature
-keep,includedescriptorclasses class app.sniff.**$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class app.sniff.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class app.sniff.**
-keepclassmembers class app.sniff.<1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers enum app.sniff.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
