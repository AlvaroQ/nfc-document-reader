import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Photo decoding: an optional artifact, so that the core and the engines do
// not carry a JPEG 2000 decoder (native code) that many integrators replace.
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.dokka)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    `maven-publish`
}

kotlin {
    explicitApi()

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()

    android {
        namespace = "io.github.alvaroq.nfcdocumentreader.photo"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {}
        withDeviceTest {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    sourceSets {
        androidMain.dependencies {
            api(project(":nfc-document-reader-core"))
            implementation(libs.jp2.android)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.androidx.test.runner)
            implementation(libs.androidx.test.junit)
            implementation(libs.jp2.android)
        }
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

registerDependencyLicenseCheck(CheckDependencyLicenses.PERMISSIVE)

configurePublication(
    displayName = "NFC Document Reader: photo decoding",
    summary = "Optional face image decoding (JPEG and JPEG 2000) for NFC Document Reader.",
)
