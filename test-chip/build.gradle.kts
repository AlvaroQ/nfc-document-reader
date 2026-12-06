import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// A simulated ICAO 9303 chip for tests: synthetic documents signed by a
// throwaway authority, and the chip side of the protocols. Never a real document.
plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.dokka)
    `maven-publish`
}

kotlin {
    explicitApi()

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
    withSourcesJar()
}

// A Kotlin/JVM project declares no publication of its own.
publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}

dependencies {
    implementation(libs.bcprov)
    implementation(libs.bcpkix)
    testImplementation(libs.kotlin.test)
}

registerDependencyLicenseCheck(CheckDependencyLicenses.PERMISSIVE)

// The tests drive the Go engine against the simulated chip: chipclient is a
// small program of the engine's Go module that reads a chip served over TCP.
// It is built here, so the tests need no prebuilt binary; a missing Go
// toolchain fails the build. It is up to date while the Go sources are unchanged.
val goDir = rootProject.file("engine-gmrtd/go")
val chipclientBinary = layout.buildDirectory.file("chipclient/chipclient")
val buildChipclient = tasks.register<Exec>("buildChipclient") {
    group = "verification"
    description = "Builds the chipclient test program of the Go engine."
    workingDir = goDir
    inputs.files(fileTree(goDir) { include("**/*.go", "**/go.mod", "**/go.sum") })
    outputs.file(chipclientBinary)
    commandLine("go", "build", "-o", chipclientBinary.get().asFile.path, "./cmd/chipclient")
}

tasks.test {
    dependsOn(buildChipclient)
    systemProperty("chipclient", chipclientBinary.get().asFile.path)
}

configurePublication(
    displayName = "NFC Document Reader: test chip",
    summary = "Simulated ICAO 9303 chip and synthetic documents for testing NFC Document Reader; it never holds data of a real document.",
)
