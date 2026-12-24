plugins {
    id("boxpilot.feature")
}

android {
    namespace = "io.github.billblueinnit.boxpilot.home"
}

dependencies {
    implementation(projects.core.vpn)
}
