import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Command-line helper: turns a CSCA master list into the certificate files an
// integrator hands to the library as trust anchors. Ships no certificate data.
plugins {
    alias(libs.plugins.kotlinJvm)
    application
}

kotlin {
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
}

application {
    mainClass.set("io.github.alvaroq.nfcdocumentreader.trustlistcli.MainKt")
    applicationName = "trust-list-cli"
}

dependencies {
    implementation(libs.bcprov)
    implementation(libs.bcpkix)
    testImplementation(libs.kotlin.test)
}

registerDependencyLicenseCheck(CheckDependencyLicenses.PERMISSIVE)
