plugins {
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.androidKotlinMultiplatformLibrary) apply false
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.dokka) apply false
    base
}

// One minimum iOS version for every Kotlin module with an iOS target. It must
// match Package.swift and build-binding-ios.sh (checked by checkIosMinVersion).
val iosMinVersion = libs.versions.ios.minVersion.get()
val konanOsVersionKeys = mapOf(
    "iosArm64" to "osVersionMin.ios_arm64",
    "iosSimulatorArm64" to "osVersionMin.ios_simulator_arm64",
)

subprojects {
    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
            targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
                val key = konanOsVersionKeys[name] ?: return@configureEach
                val override = "-Xoverride-konan-properties=$key=$iosMinVersion"
                compilerOptions.freeCompilerArgs.add(override)
                binaries.all { freeCompilerArgs += override }
            }
        }
    }
}

allprojects {
    group = providers.gradleProperty("GROUP").get()
    version = providers.gradleProperty("VERSION").get()
}

// Fails when the minimum iOS version of the Kotlin targets (version catalog)
// and the ones declared by Package.swift and the Go binding script disagree.
val checkIosMinVersion by tasks.registering {
    group = "verification"
    description = "Checks that every declared minimum iOS version matches the version catalog."
    val expected = iosMinVersion
    val packageSwift = layout.projectDirectory.file("Package.swift")
    val bindingScript = layout.projectDirectory.file("engine-gmrtd/build-binding-ios.sh")
    inputs.property("expected", expected)
    inputs.files(packageSwift, bindingScript)
    doLast {
        val major = expected.substringBefore(".")
        val declared = mapOf(
            "Package.swift" to Regex("""\.iOS\(\.v(\d+)\)""").find(packageSwift.asFile.readText())?.groupValues?.get(1),
            "build-binding-ios.sh" to Regex("""-iosversion=(\d+)""").find(bindingScript.asFile.readText())?.groupValues?.get(1),
            "build-binding-ios.sh (Info.plist)" to
                Regex("""MinimumOSVersion -string (\d+)""").find(bindingScript.asFile.readText())?.groupValues?.get(1),
        )
        val wrong = declared.filterValues { it != major }
        check(wrong.isEmpty()) {
            "Minimum iOS version differs from the catalog entry ios-minVersion ($expected): $wrong"
        }
    }
}

tasks.named("check") { dependsOn(checkIosMinVersion) }

// Fails when the version Package.swift downloads (the tag of the release that
// holds the zipped XCFramework) differs from VERSION in gradle.properties.
val checkSwiftPackageVersion by tasks.registering {
    group = "verification"
    description = "Checks that the release version in Package.swift matches VERSION in gradle.properties."
    val expected = providers.gradleProperty("VERSION").get()
    val packageSwift = layout.projectDirectory.file("Package.swift")
    inputs.property("expected", expected)
    inputs.file(packageSwift)
    doLast {
        val text = packageSwift.asFile.readText()
        val declared = Regex("""(?m)^let version = "([^"]+)"$""").find(text)?.groupValues?.get(1)
        check(declared != null) { "Package.swift has no line of the form: let version = \"...\"" }
        check(declared == expected) {
            "Package.swift downloads release $declared, but VERSION in gradle.properties is $expected."
        }
        // The URL must be built from that constant, or the check above says nothing about it.
        check(text.contains("/releases/download/\\(version)/NfcDocumentReader.xcframework.zip")) {
            "The download URL in Package.swift is not built from the version constant."
        }
    }
}

tasks.named("check") { dependsOn(checkSwiftPackageVersion) }

// Swift package release archive. Not part of `check`: it needs the XCFramework,
// which only macOS builds. Nothing is uploaded; the archive goes to
// build/swift-package. The checksum only holds for the archive that is
// uploaded (see CONTRIBUTING.md, "Publishing").
val swiftPackageScript = layout.projectDirectory.file("swift/scripts/package-release.sh")
val xcframeworkTask = ":nfc-document-reader-gmrtd:assembleNfcDocumentReaderReleaseXCFramework"

tasks.register<Exec>("archiveSwiftPackage") {
    group = "publishing"
    description = "Zips the release XCFramework deterministically and writes its checksum into Package.swift."
    dependsOn(xcframeworkTask)
    commandLine(swiftPackageScript.asFile.absolutePath, "archive")
}

tasks.register<Exec>("verifySwiftPackageChecksum") {
    group = "verification"
    description = "Fails unless the checksum in Package.swift is the one of the archive built from the current XCFramework."
    dependsOn(xcframeworkTask)
    commandLine(swiftPackageScript.asFile.absolutePath, "verify")
}

// Release gate: a release (-Prelease=true) runs this before any publish task,
// so that an unsigned build or a snapshot cannot go out by accident. Local
// publications (no -Prelease) stay possible without a key.
val checkReleaseReady by tasks.registering {
    group = "publishing"
    description = "Fails unless a signing key is supplied and the version is not a snapshot."
    val hasKey = providers.gradleProperty("signingInMemoryKey").isPresent
    val artifactVersion = providers.gradleProperty("VERSION").get()
    doLast {
        check(hasKey) {
            "A release needs a signing key: set the Gradle properties signingInMemoryKey " +
                "(ASCII-armoured private key) and signingInMemoryKeyPassword. See CONTRIBUTING.md, \"Publishing\"."
        }
        check(!artifactVersion.endsWith("-SNAPSHOT")) { "A release cannot use the snapshot version $artifactVersion." }
    }
}

// One run over every published module: publishes to build/verifyPublication/repo
// and checks the files and the POM metadata of each publication. Not part of
// `check`, because it assembles every artifact, the iOS ones included.
val verifyPublication by tasks.registering {
    group = "verification"
    description = "Publishes every module to a directory in build/ and checks the files and POM metadata."
    // Every published module is named nfc-document-reader-*; the CLI tool is not published.
    dependsOn(
        subprojects.filter { it.name.startsWith("nfc-document-reader-") && it.name != "nfc-document-reader-trust-list-cli" }
            .map { "${it.path}:verifyPublication" },
    )
}

// The publication directory is emptied before each check, so that a file left
// by an earlier run cannot hide a missing one.
tasks.register<Delete>("cleanVerificationRepository") {
    delete(layout.buildDirectory.dir("verifyPublication"))
}

// The Swift example of README.md ("Use (iOS)") is compiled by the Swift test
// target as swift/Tests/.../ReadmeExample.swift. Fails when the first swift
// block after that heading has a line that file does not hold, in order
// (the same rule as ReadmeExampleTest does for the Kotlin example).
val checkReadmeSwiftExample by tasks.registering {
    group = "verification"
    description = "Checks that ReadmeExample.swift holds every line of the Swift example of README.md."
    val readme = layout.projectDirectory.file("README.md")
    val example = layout.projectDirectory.file("swift/Tests/NfcDocumentReaderSwiftTests/ReadmeExample.swift")
    inputs.files(readme, example)
    doLast {
        fun normalised(lines: List<String>) =
            lines.map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }

        val lines = readme.asFile.readLines()
        val heading = lines.indexOfFirst { it.trim() == "## Use (iOS)" }
        check(heading >= 0) { "README.md has no '## Use (iOS)' section" }
        val start = (heading until lines.size).firstOrNull { lines[it].trim() == "```swift" }
        check(start != null) { "README.md has no swift block after '## Use (iOS)'" }
        val end = (start + 1 until lines.size).first { lines[it].trim() == "```" }
        val source = normalised(example.asFile.readLines())
        var next = 0
        val missing = normalised(lines.subList(start + 1, end)).filter { line ->
            val found = (next until source.size).firstOrNull { source[it] == line }
            if (found != null) next = found + 1
            found == null
        }
        check(missing.isEmpty()) { "Lines of the README Swift example missing from ReadmeExample.swift: $missing" }
    }
}

tasks.named("check") { dependsOn(checkReadmeSwiftExample) }
