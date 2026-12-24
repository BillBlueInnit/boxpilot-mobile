import com.android.build.api.dsl.ApplicationExtension
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/** Signing comes from key.properties or the environment; neither is in the repository. */
val signing = Properties().apply {
    rootProject.file("key.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}
fun secret(name: String, variable: String): String? = signing.getProperty(name) ?: System.getenv(variable)
val keystore = secret("storeFile", "BOXPILOT_KEYSTORE_FILE")?.let(::file)?.takeIf { it.exists() }

configure<ApplicationExtension> {
    namespace = "io.github.billblueinnit.boxpilot"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        // The id of the earlier versions, so an update keeps their data.
        applicationId = "io.github.billblueinnit.boxpilot"
        minSdk = 29
        targetSdk = 36
        versionName = rootProject.file("../shared/version.txt").readText().trim()
        // Earlier versions used the CI run number times 100.
        versionCode = 2_000_000 + (System.getenv("BUILD_NUMBER")?.toIntOrNull() ?: 0)
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // scripts/gen-licenses.py writes the list both apps show.
    sourceSets["main"].assets.directories.add("../../shared/licenses")

    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = keystore
                storePassword = secret("storePassword", "BOXPILOT_KEYSTORE_PASSWORD")
                keyAlias = secret("keyAlias", "BOXPILOT_KEY_ALIAS")
                keyPassword = secret("keyPassword", "BOXPILOT_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Installs beside the real app, so tests never touch its data.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the key this still builds, for testing only.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // One APK per ABI: a universal one would carry three cores.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    packaging {
        // Compressed native libraries: about 40 MB to download instead of 100.
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "DebugProbesKt.bin")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures.compose = true

    lint {
        disable += setOf("MissingTranslation", "ExtraTranslation")
        abortOnError = true
        // CI runs all of lint; the short version before a release build only repeats it.
        checkReleaseBuilds = false
    }
}

kotlin.compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("gradle/compose-stability.conf"))
}

dependencies {
    implementation(projects.core.designsystem)
    implementation(projects.core.engine)
    implementation(projects.core.vpn)
    implementation(projects.feature.home)
    implementation(projects.feature.nodes)
    implementation(projects.feature.rules)
    implementation(projects.feature.activity)
    implementation(projects.feature.settings)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.navigation.suite)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.activity.compose)
    implementation(libs.appcompat)
    implementation(libs.core.ktx)
    implementation(libs.core.splashscreen)
    implementation(libs.serialization.json)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.compose.test.junit4)
    androidTestImplementation(libs.compose.test.accessibility)
}
