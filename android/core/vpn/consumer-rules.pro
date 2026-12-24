# Go calls these classes and methods by name through gomobile's JNI bridge.
-keep class go.** { *; }
-keep class io.nekohasekai.libbox.** { *; }
# Implements libbox interfaces Go calls back.
-keep class io.github.billblueinnit.boxpilot.vpn.** { *; }
-dontwarn io.nekohasekai.libbox.**
