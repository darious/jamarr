# kotlinx.serialization: keep generated serializers of our own @Serializable classes.
-keepclassmembers @kotlinx.serialization.Serializable class com.jamarr.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.jamarr.** {
    kotlinx.serialization.KSerializer serializer(...);
}
