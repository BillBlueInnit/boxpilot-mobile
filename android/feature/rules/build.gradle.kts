plugins {
    id("boxpilot.feature")
}

android {
    namespace = "io.github.billblueinnit.boxpilot.rules"
}

dependencies {
    // The list of installed apps, for rules that match one.
    implementation(projects.core.vpn)
    implementation(libs.reorderable)
}
