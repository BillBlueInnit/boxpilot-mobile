plugins {
    id("boxpilot.library")
}

android {
    namespace = "io.github.billblueinnit.boxpilot.engine"
    defaultConfig.consumerProguardFiles("consumer-rules.pro")
    sourceSets["main"].kotlin.directories.add("src/generated/kotlin")
}

val bindings = file("src/generated/kotlin")
if (!bindings.exists()) {
    logger.warn("The Rust bindings are missing: run scripts/build-rust.sh android")
}

dependencies {
    api(libs.coroutines.android)
    api(libs.collections.immutable)
    implementation(libs.core.ktx)
    implementation("${libs.jna.get()}@aar")
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
