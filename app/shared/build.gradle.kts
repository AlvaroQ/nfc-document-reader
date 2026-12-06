import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The screens and the presentation logic of the consumer app, written once for
// Android and iOS. The Android application (app/android) and the Xcode project
// (app/ios) are thin hosts around it. Nothing here is published.
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    android {
        namespace = "io.github.alvaroq.nfcdocumentreader.app.shared"
        // Compose 1.13 asks for API level 37.1 (a minor release of 37).
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 1 }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {}
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    // iOS: the gmrtd engine is Go code in a static framework (Facade). It is
    // linked into the one framework the Xcode project embeds, exactly as the
    // library's own framework does (see engine-gmrtd/build.gradle.kts).
    val binding = project(":nfc-document-reader-gmrtd").projectDir.resolve("ios/Facade.xcframework")
    listOf(iosArm64() to "ios-arm64", iosSimulatorArm64() to "ios-arm64_x86_64-simulator").forEach { (target, slice) ->
        val frameworks = binding.resolve(slice).absolutePath
        target.binaries.all {
            // libresolv: the Go runtime resolves names through it.
            linkerOpts("-F$frameworks", "-framework", "Facade", "-lresolv")
        }
        target.binaries.framework {
            baseName = "NfcDocumentReaderShared"
            isStatic = false
            binaryOption("bundleId", "io.github.alvaroq.nfcdocumentreader.app.shared")
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":nfc-document-reader-core"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
        }
        androidMain.dependencies {
            implementation(project(":nfc-document-reader-gmrtd"))
            implementation(project(":nfc-document-reader-jmrtd"))
            implementation(project(":nfc-document-reader-photo"))
            // Camera reading of the document key (app only; see app/README.md).
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.camera.core)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.view)
            implementation(libs.mlkit.text.recognition)
        }
        iosMain.dependencies {
            implementation(project(":nfc-document-reader-gmrtd"))
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

// The binding is read by the linker through options Gradle does not track: a
// rebuilt binding must invalidate the link tasks (same as the engine module).
val iosBinding = project(":nfc-document-reader-gmrtd").projectDir.resolve("ios/Facade.xcframework")
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink>().configureEach { inputs.dir(iosBinding) }

// ReadmeExampleTest reads the README and the example file, which Gradle does not
// see as inputs of the test: without this, a change to either leaves it "up to date".
tasks.matching { it.name == "testAndroidHostTest" }.configureEach {
    inputs.file(rootProject.layout.projectDirectory.file("README.md")).withPropertyName("readme")
    inputs.dir(layout.projectDirectory.dir("src/androidMain")).withPropertyName("androidMainSources")
}

// The app ships both engines, so it may carry the LGPL of JMRTD, and the camera
// reading of Android uses ML Kit, under Google's own terms (see app/README.md).
// Only this module accepts them: every published module keeps a permissive-only policy.
registerDependencyLicenseCheck(CheckDependencyLicenses.APP)
