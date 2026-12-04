# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class io.github.codemastervy.nvrview.**$$serializer { *; }
-keepclassmembers class io.github.codemastervy.nvrview.** { *** Companion; }
-keepclasseswithmembers class io.github.codemastervy.nvrview.** { kotlinx.serialization.KSerializer serializer(...); }
# NanoHTTPD
-keep class fi.iki.elonen.** { *; }
-dontwarn org.slf4j.**
