import com.android.build.api.dsl.LibraryExtension

plugins {
    id("boxpilot.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

extensions.getByType<LibraryExtension>().buildFeatures.compose = true

composeCompiler {
    // The generated engine records are immutable data classes.
    stabilityConfigurationFiles.add(
        rootProject.layout.projectDirectory.file("gradle/compose-stability.conf"),
    )
}

dependencies {
    "implementation"(platform(libs.findLibrary("compose-bom").get()))
    "implementation"(libs.findLibrary("compose-ui").get())
    "implementation"(libs.findLibrary("compose-material3").get())
    "implementation"(libs.findLibrary("compose-tooling-preview").get())
    "debugImplementation"(libs.findLibrary("compose-tooling").get())
}
