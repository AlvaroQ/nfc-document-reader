// The Android application: a host for the shared Compose code. It must be a
// separate module because an Android application cannot be a Kotlin
// Multiplatform module under the current Android Gradle plugin.
plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "io.github.alvaroq.nfcdocumentreader.app.android"
    // Compose 1.13 asks applications for API level 37.1 (a minor release of 37).
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 1 }
    }

    defaultConfig {
        // Different from the earlier samples, so both can be installed side by side.
        applicationId = "io.github.alvaroq.nfcdocumentreader.app"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        versionCode = 1
        versionName = providers.gradleProperty("VERSION").get()
    }

    packaging {
        // The JMRTD engine brings three Bouncy Castle jars that carry files
        // with the same names. An application using that engine needs this.
        resources.excludes += setOf(
            "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            "META-INF/{LICENSE,NOTICE}.md",
        )
    }

    buildTypes {
        release {
            // Shrinks the application and Compose; see proguard-rules.pro for what is kept.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":app:shared"))
    implementation(libs.compose.runtime)
    implementation(libs.androidx.activity.compose)
}
