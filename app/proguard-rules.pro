# Preserve stack trace metadata, generics, and reflection annotations
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*

# App kotlinx.serialization models (defensive complement to bundled consumer rules)
-keep class com.steamdepot.android.**$$serializer { *; }
-keepclassmembers class com.steamdepot.android.** {
    *** Companion;
}
-keepclasseswithmembers class com.steamdepot.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# JavaSteam reflective handlers, unified RPC services, headers, enums, and callbacks
-keepclassmembers class * extends in.dragonbra.javasteam.steam.handlers.ClientMsgHandler {
    public <init>();
}
-keepclassmembers class * extends in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.UnifiedService {
    public <init>(in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages);
}
-keepclassmembers class * implements in.dragonbra.javasteam.base.ISteamSerializable {
    public <init>();
    *;
}
-keepclassmembers class * implements in.dragonbra.javasteam.base.ISteamSerializableHeader {
    public <init>();
    *;
}
-keepclassmembers class * implements in.dragonbra.javasteam.base.ISteamSerializableMessage {
    public <init>();
    *;
}
-keep class in.dragonbra.javasteam.generated.** { *; }
-keep class in.dragonbra.javasteam.enums.** { *; }
-keep class in.dragonbra.javasteam.steam.steamclient.callbackmgr.** { *; }
-keep class * extends in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackMsg { *; }
-keep class in.dragonbra.javasteam.types.KeyValue** { *; }

# Protobuf-java: keep reflective members on reachable messages & builders only
-keepclassmembers class * extends com.google.protobuf.GeneratedMessage {
    *;
}
-keepclassmembers class * extends com.google.protobuf.GeneratedMessage$Builder {
    *;
}
-keepclassmembers class * implements com.google.protobuf.ProtocolMessageEnum {
    public static ** forNumber(int);
    public static ** valueOf(...);
    public static **[] values();
}
-keep class com.google.protobuf.Descriptors** { *; }

# BouncyCastle JCE provider (algorithms are registered dynamically via Class.forName)
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# zstd-jni native bindings
-keep class com.github.luben.zstd.** { *; }
-dontwarn com.github.luben.zstd.**

# XZ / LZMA decompression
-keep class org.tukaani.xz.** { *; }

# Suppress optional desktop JVM references from OkHttp/Ktor/Protobuf/JavaSteam
-dontwarn javax.naming.**
-dontwarn java.lang.management.**
-dontwarn sun.misc.Unsafe
-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
