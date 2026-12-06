rootProject.name = "nfc-document-reader"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

// Project names are the published artifact ids.
fun module(name: String, dir: String) {
    include(":$name")
    project(":$name").projectDir = file(dir)
}

module("nfc-document-reader-core", "core")
module("nfc-document-reader-jmrtd", "engine-jmrtd")
module("nfc-document-reader-gmrtd", "engine-gmrtd")
module("nfc-document-reader-photo", "photo")
module("nfc-document-reader-trust-list", "trust-list")
module("nfc-document-reader-testchip", "test-chip")
module("nfc-document-reader-trust-list-cli", "tools/trust-list-cli")

// The consumer app: shared Compose code plus the Android application. The iOS
// app is the Xcode project in app/ios, which embeds the shared framework.
include(":app:shared", ":app:android")
