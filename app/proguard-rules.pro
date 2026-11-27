# kotlinx.serialization 依赖反射访问序列化器
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.verastream.**$$serializer { *; }
-keepclassmembers class com.verastream.** {
    *** Companion;
}
-keepclasseswithmembers class com.verastream.** {
    kotlinx.serialization.KSerializer serializer(...);
}
