plugins {
    id("boxpilot.feature")
}

android {
    namespace = "io.github.billblueinnit.boxpilot.settings"
}

dependencies {
    implementation(projects.core.vpn)
    implementation(libs.appcompat)
}
