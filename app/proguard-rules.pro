# Relay's own code is small: keep all of it, unrenamed, so serialization, reflection-free JSON
# and crash logs behave exactly as in debug builds. Shrinking still removes unused library code.
-dontobfuscate
-keep class dev.relay.tv.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable

# kotlinx.serialization (its own rules cover most of this; kept explicit for safety)
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class ** { kotlinx.serialization.KSerializer serializer(...); }

# Media3 loads the FFmpeg audio renderer by reflection, and the decoder calls into Java from JNI.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class org.jellyfin.** { *; }
-dontwarn org.jellyfin.**

# OkHttp / Okio optional platform classes
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# FFmpeg decoders (NextLib): its native code reaches back into these classes by name.
-keep class io.github.anilbeesetti.nextlib.** { *; }

# MBassador discovers private event subscriptions by annotation.
-keepclassmembers class com.hierynomus.smbj.** {
    @net.engio.mbassy.listener.Handler <methods>;
}
# Android SMBJ uses NTLM, skipping the non-Android SPNEGO factory.
-dontwarn org.ietf.jgss.GSSContext
-dontwarn org.ietf.jgss.GSSCredential
-dontwarn org.ietf.jgss.GSSException
-dontwarn org.ietf.jgss.GSSManager
-dontwarn org.ietf.jgss.GSSName
-dontwarn org.ietf.jgss.Oid
# SMBJ subscriptions use no MBassador expression-language filters.
-dontwarn javax.el.BeanELResolver
-dontwarn javax.el.ELContext
-dontwarn javax.el.ELResolver
-dontwarn javax.el.ExpressionFactory
-dontwarn javax.el.FunctionMapper
-dontwarn javax.el.ValueExpression
-dontwarn javax.el.VariableMapper
# SubscriptionFactory looks up this exact constructor via Class.getConstructor.
-keep,includedescriptorclasses class net.engio.mbassy.dispatch.ReflectiveHandlerInvocation {
    public <init>(net.engio.mbassy.subscription.SubscriptionContext);
}
