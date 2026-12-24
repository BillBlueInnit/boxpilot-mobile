plugins {
    id("boxpilot.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

dependencies {
    "implementation"(project(":core:designsystem"))
    "implementation"(project(":core:engine"))
    "implementation"(libs.findLibrary("navigation-compose").get())
    "implementation"(libs.findLibrary("lifecycle-runtime-compose").get())
    "implementation"(libs.findLibrary("lifecycle-viewmodel-compose").get())
    "implementation"(libs.findLibrary("activity-compose").get())
    "implementation"(libs.findLibrary("collections-immutable").get())
    "implementation"(libs.findLibrary("serialization-json").get())
}
