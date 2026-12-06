import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Trust anchors from a CSCA master list downloaded on the device: an optional
// artifact, so that the core ships no certificate data and makes no network
// request. The list is verified before any certificate in it is used.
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
        namespace = "io.github.alvaroq.nfcdocumentreader.trustlist"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {}
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":nfc-document-reader-core"))
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.bcprov)
            implementation(libs.bcpkix)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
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
    displayName = "NFC Document Reader: trust list",
    summary = "Optional trust anchors for NFC Document Reader, taken from a CSCA master list that is downloaded and verified on the device.",
)
