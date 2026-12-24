plugins {
    id("boxpilot.compose")
}

android {
    namespace = "io.github.billblueinnit.boxpilot.design"
    sourceSets["main"].res.directories.add("src/generated/res")
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.material3)
    api(projects.core.engine)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.graphics.shapes)
    implementation(libs.materialkolor)
    testImplementation(libs.junit)
}
