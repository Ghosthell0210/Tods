# Mantener clases JNI y callbacks de hev-socks5-tunnel y WebRTC
-keep class hev.htproxy.** { *; }
-keep class org.webrtc.** { *; }
-keepclassmembers class * {
    native <methods>;
}
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn org.webrtc.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.**

