# JNA finds the callback interfaces and structures UniFFI declares by reflection.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class io.github.billblueinnit.boxpilot.ffi.** { *; }
-dontwarn java.awt.**
