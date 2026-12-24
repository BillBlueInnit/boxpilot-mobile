plugins {
    id("boxpilot.library")
}

android {
    namespace = "io.github.billblueinnit.boxpilot.vpn"
    defaultConfig.consumerProguardFiles("consumer-rules.pro")
}

dependencies {
    api(projects.core.engine)
    implementation(projects.core.designsystem)
    implementation(project(path = ":core:libbox", configuration = "default"))
    implementation(libs.core.ktx)
    testImplementation(libs.junit)
}
