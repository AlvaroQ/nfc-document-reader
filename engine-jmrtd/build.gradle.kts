import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The JMRTD engine: an optional artifact, because JMRTD is LGPL (see LICENSING.md here).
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
        namespace = "io.github.alvaroq.nfcdocumentreader.jmrtd"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {}
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    sourceSets {
        androidMain.dependencies {
            api(project(":nfc-document-reader-core"))
            implementation(libs.jmrtd)
            implementation(libs.bcprov)
            implementation(libs.bcpkix)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(project(":nfc-document-reader-testchip"))
        }
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

// S4: this artifact, and only this one, may carry LGPL dependencies.
registerDependencyLicenseCheck(CheckDependencyLicenses.PERMISSIVE_AND_LGPL)

configurePublication(
    displayName = "NFC Document Reader: JMRTD engine",
    summary = "Optional Android NFC engine of NFC Document Reader built on JMRTD; it depends on LGPL libraries (JMRTD, SCUBA and cert-cvc), while the code of this artifact is Apache-2.0.",
)
