# SkyDive keeps release builds unobfuscated (isMinifyEnabled = false).
# These rules are ready for a future minified build.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-keep class com.skydive.assistant.data.** { *; }
-keep class com.skydive.assistant.agent.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
