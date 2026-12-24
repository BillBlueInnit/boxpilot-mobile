import com.android.build.api.dsl.LibraryExtension

plugins {
    id("com.android.library")
}

configureAndroid(extensions.getByType<LibraryExtension>())
