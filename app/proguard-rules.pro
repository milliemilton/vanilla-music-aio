# Never obfuscate releases
-dontobfuscate

# jaudiotagger loads audio readers/writers and picture formats dynamically
-keep class org.jaudiotagger.** { *; }
-dontwarn org.jaudiotagger.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn org.jaudiotagger.tag.images.**

# Chromaprint JNI bridge (fpcalc, arm64-v8a only)
-keep class com.geecko.fpcalc.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
