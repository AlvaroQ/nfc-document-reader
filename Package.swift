// swift-tools-version:5.9
import Foundation
import PackageDescription

// The iOS distribution: one XCFramework with the Kotlin library and the gmrtd
// engine (Go) linked in, plus a small Swift layer on top.
//
// The binary target has two sources, chosen when the manifest is evaluated, so
// that nobody edits this file to switch between them:
//
// - Local: when the XCFramework built in this checkout exists, it is used.
//     ./gradlew :nfc-document-reader-gmrtd:assembleNfcDocumentReaderReleaseXCFramework
//   The folder lives under build/, which git ignores, so a package fetched by
//   URL never has it and always takes the remote case.
// - Remote: otherwise SwiftPM downloads the zipped XCFramework attached to the
//   release whose tag is `version`, and verifies it against `checksum`.
//   Setting NFC_DOCUMENT_READER_REMOTE=1 forces this case even in a checkout
//   that has the local build (it is how the remote branch is exercised).
//
// `version` must equal VERSION in gradle.properties (checked by
// checkSwiftPackageVersion, part of `./gradlew check`). `checksum` is written
// by `./gradlew archiveSwiftPackage`, and only holds for the exact archive that
// gets uploaded: the Go part of the XCFramework is not reproducible bit by bit,
// so build once, archive, write the checksum, tag, and upload that same file
// (CONTRIBUTING.md, "Publishing"). Keep these two lines on their own: the
// tooling reads and rewrites them.
let version = "0.1.0"
let checksum = "bc2ea71fe8cfb088d5b91519779778b2a8b5bac00f1fc8a2cb8162261b300e10"

let localBinary = "engine-gmrtd/build/XCFrameworks/release/NfcDocumentReader.xcframework"
let useLocalBinary = ProcessInfo.processInfo.environment["NFC_DOCUMENT_READER_REMOTE"] == nil
    && FileManager.default.fileExists(atPath: "\(Context.packageDirectory)/\(localBinary)")

let binaryTarget: Target = useLocalBinary
    ? .binaryTarget(name: "NfcDocumentReader", path: localBinary)
    : .binaryTarget(
        name: "NfcDocumentReader",
        url: "https://github.com/alvaroq/nfc-document-reader/releases/download/\(version)/NfcDocumentReader.xcframework.zip",
        checksum: checksum
    )

let package = Package(
    name: "NfcDocumentReader",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "NfcDocumentReader", targets: ["NfcDocumentReaderSwift"]),
    ],
    targets: [
        binaryTarget,
        .target(
            name: "NfcDocumentReaderSwift",
            dependencies: ["NfcDocumentReader"],
            path: "swift/Sources/NfcDocumentReaderSwift",
            swiftSettings: [.enableExperimentalFeature("StrictConcurrency")]
        ),
        .testTarget(
            name: "NfcDocumentReaderSwiftTests",
            dependencies: ["NfcDocumentReaderSwift"],
            path: "swift/Tests/NfcDocumentReaderSwiftTests",
            swiftSettings: [.enableExperimentalFeature("StrictConcurrency")]
        ),
    ]
)
