plugins {
    id("boxpilot.feature")
}

android {
    namespace = "io.github.billblueinnit.boxpilot.nodes"
}

dependencies {
    implementation(libs.zxing)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.compose)
}
