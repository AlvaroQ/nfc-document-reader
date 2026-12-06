import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

// The gmrtd engine: the default engine on Android. gmrtd is Go code, bound
// with gomobile by build-binding.sh into libs/ and src/androidMain/jniLibs/.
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
        namespace = "io.github.alvaroq.nfcdocumentreader.gmrtd"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withDeviceTest {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
        optimization {
            consumerKeepRules.publish = true
            consumerKeepRules.file("consumer-rules.pro")
        }
        packaging {
            // The device test APK packs the three BouncyCastle jars of the
            // simulated chip, which carry the same licence file names.
            resources.excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/{AL2.0,LGPL2.1}",
                "META-INF/{LICENSE,NOTICE}.md",
            )
        }
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    // iOS: the binding is a static framework built by build-binding-ios.sh.
    // What an application gets is one dynamic framework with the Go code
    // linked in: ./gradlew :nfc-document-reader-gmrtd:assembleNfcDocumentReaderReleaseXCFramework
    val xcframework = XCFramework("NfcDocumentReader")
    listOf(iosArm64() to "ios-arm64", iosSimulatorArm64() to "ios-arm64_x86_64-simulator").forEach { (target, slice) ->
        val frameworks = projectDir.resolve("ios/Facade.xcframework/$slice").absolutePath
        target.compilations.getByName("main").cinterops.create("facade") {
            compilerOpts("-fmodules", "-F$frameworks")
        }
        target.binaries.all {
            // libresolv: the Go runtime resolves names through it.
            linkerOpts("-F$frameworks", "-framework", "Facade", "-lresolv")
        }
        target.binaries.framework {
            baseName = "NfcDocumentReader"
            isStatic = false
            binaryOption("bundleId", "io.github.alvaroq.nfcdocumentreader")
            binaryOption("bundleShortVersionString", project.version.toString().substringBefore("-"))
            export(project(":nfc-document-reader-core"))
            xcframework.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":nfc-document-reader-core"))
        }
        androidMain.dependencies {
            implementation(files("libs/gmrtd-facade.jar"))
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        iosTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        // The tests that need no document run on a device too: there is no Android host test here.
        getByName("androidDeviceTest").kotlin.srcDir("src/commonTest/kotlin")
        getByName("androidDeviceTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.androidx.test.runner)
            implementation(libs.androidx.test.junit)
            implementation(project(":nfc-document-reader-testchip"))
        }
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

registerDependencyLicenseCheck(CheckDependencyLicenses.PERMISSIVE)

// The Go side of the engine has its own tests: the facade (which decides the
// verification verdicts), the Brainpool curves and the gmrtd copy. Each is a
// Go module, so each needs its own `go test`. They are part of `check`; Go's
// own test cache keeps an unchanged module fast. Needs `go` on the PATH.
val goTest = tasks.register("goTest") {
    group = "verification"
    description = "Runs the Go tests of the facade, the Brainpool curves and the gmrtd copy."
}
mapOf(
    "Facade" to "go",
    "Brainpool" to "go/third_party/brainpool",
    "Gmrtd" to "go/third_party/gmrtd",
).forEach { (name, dir) ->
    val moduleTest = tasks.register<Exec>("goTest$name") {
        group = "verification"
        description = "Runs go test ./... in $dir."
        workingDir = projectDir.resolve(dir)
        commandLine("go", "test", "./...")
    }
    goTest.configure { dependsOn(moduleTest) }
}
// The iOS binding reaches the compiler and the linker through options (-F,
// -framework), which Gradle does not track: without this, a rebuilt binding
// leaves the Kotlin translation and the linked framework "up to date".
val iosBinding = projectDir.resolve("ios/Facade.xcframework")
tasks.withType<org.jetbrains.kotlin.gradle.tasks.CInteropProcess>().configureEach { inputs.dir(iosBinding) }
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink>().configureEach { inputs.dir(iosBinding) }

// The Go bindings are binaries kept in the repository. binaries.sha256 lists
// the SHA-256 of each file; a binary changed without its line, a missing
// file or one that is not listed fails `check`. The build-binding scripts
// rewrite the list.
val verifyGoBinaries = tasks.register("verifyGoBinaries") {
    group = "verification"
    description = "Checks the Go binding binaries against binaries.sha256."
    val root = projectDir
    val list = projectDir.resolve("binaries.sha256")
    val jar = projectDir.resolve("libs/gmrtd-facade.jar")
    val folders = listOf("src/androidMain/jniLibs", "ios/Facade.xcframework").map { projectDir.resolve(it) }
    inputs.file(list)
    inputs.file(jar)
    folders.forEach { inputs.dir(it) }
    val marker = layout.buildDirectory.file("verifyGoBinaries/ok")
    outputs.file(marker)
    doLast {
        val expected = list.readLines().filter { it.isNotBlank() }.associate { line ->
            val (hash, path) = line.split(Regex("\\s+"), limit = 2)
            path to hash
        }
        val present = (listOf(jar) + folders.flatMap { folder ->
            folder.walkTopDown().filter { it.isFile && it.name != ".DS_Store" }.toList()
        }).associateBy { it.relativeTo(root).invariantSeparatorsPath }
        val problems = mutableListOf<String>()
        (expected.keys - present.keys).sorted().forEach { problems += "$it: listed, but the file is missing" }
        (present.keys - expected.keys).sorted().forEach { problems += "$it: not listed" }
        present.filterKeys { it in expected }.toSortedMap().forEach { (path, file) ->
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != expected[path]) problems += "$path: does not match its checksum"
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "The Go bindings do not match binaries.sha256:\n  " + problems.joinToString("\n  ") +
                    "\nRebuild them with build-binding.sh and build-binding-ios.sh, which rewrite the list.",
            )
        }
        marker.get().asFile.apply { parentFile.mkdirs() }.writeText("ok\n")
    }
}
tasks.named("check") { dependsOn(goTest, verifyGoBinaries) }
// A publication and an XCFramework carry the binaries: they are checked before either is made.
tasks.matching { it.name.startsWith("publish") || it.name.endsWith("XCFramework") }.configureEach {
    dependsOn(verifyGoBinaries)
}

configurePublication(
    displayName = "NFC Document Reader: gmrtd engine",
    summary = "Default NFC engine of NFC Document Reader for Android and iOS, built on a trimmed copy of the gmrtd Go library.",
)
