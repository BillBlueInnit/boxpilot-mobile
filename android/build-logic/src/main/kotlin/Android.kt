import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

internal val Project.libs
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

/** SDK levels and language settings every module shares. */
internal fun Project.configureAndroid(android: CommonExtension) {
    android.apply {
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        defaultConfig.minSdk = 29
        compileOptions.sourceCompatibility = JavaVersion.VERSION_17
        compileOptions.targetCompatibility = JavaVersion.VERSION_17
        lint.apply {
            // Translations come from one table; scripts/gen-strings.py checks them.
            disable += setOf("MissingTranslation", "ExtraTranslation")
            warningsAsErrors = false
            abortOnError = true
        }
    }
    extensions.configure<KotlinAndroidProjectExtension> {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
}
