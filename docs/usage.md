# Using the library

The [README](../README.md) shows the shortest working read for each platform.
This page holds the rest: the artifacts, the requirements of an application,
the whole iOS setup, how to read the four checks, and the defaults with the
options that relax them.

## Artifacts

| Artifact | Platform | Licence of what it brings |
|---|---|---|
| `nfc-document-reader-core` | common, Android, JVM, iOS | Apache-2.0, no copyleft dependency |
| `nfc-document-reader-gmrtd` | Android, iOS | Engine built on [gmrtd](https://github.com/gmrtd/gmrtd) (MIT) and on this project's own Brainpool code: see [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) |
| `nfc-document-reader-jmrtd` | Android | Engine built on JMRTD: **LGPL** obligations, see [its licensing note](../engine-jmrtd/LICENSING.md) |
| `nfc-document-reader-photo` | Android | Optional. Decodes the face image into a `Bitmap`; brings the JPEG 2000 decoder [JP2ForAndroid](https://github.com/ThalesGroup/JP2ForAndroid) (BSD-2-Clause, native code for four ABIs). Its native decoder writes eight fixed `I/OpenJPEG` lines to logcat for every JPEG 2000 image decoded; they hold no document data (see [SECURITY.md](../SECURITY.md)) |
| `nfc-document-reader-trust-list` | Android, iOS | Optional. Downloads a master list you name, verifies it and keeps it on the device, to give its certificates as trust anchors: see [trust-anchors.md](trust-anchors.md). The only artifact that makes a network request. On Android it brings Bouncy Castle (MIT). |
| `nfc-document-reader-testchip` | JVM, published for the tests of applications and engines | A simulated chip with synthetic documents |

Pick one engine. **gmrtd is the default choice**: it is the only engine for
iOS, so an application for both platforms gets the same engine on both, and
its licence is permissive. Take JMRTD when you need one of the points where it
differs, listed with the reasons for the choice in [engines.md](engines.md).
The library never picks an engine for you: you add one artifact and construct
its reader.

Nothing is published yet (version 0.1.0). Until it is, build from the
checkout: see [building.md](building.md).

## Android

Requirements for an application:

- API 24 or later, on a phone with NFC.
- The application must declare the `android.permission.NFC` permission in its
  manifest; no library module declares it. Declaring the `android.hardware.nfc`
  feature is the application's choice.
- A Kotlin compiler of version 2.3 or later. The library is compiled with
  Kotlin 2.4, and Kotlin promises that a compiler reads the output of the next
  version only; this build is tested with 2.4 alone. The Kotlin that the Android
  Gradle plugin brings may be older: apply the Kotlin Gradle plugin in the
  version you need.
- With the JMRTD engine, a `packaging` exclusion for the duplicated Bouncy
  Castle files: see [the app](../app/android/build.gradle.kts).
- With the trust-list artifact, network access for its https request.

The example in the README is the whole flow. `run` never throws for a failed
read, and cancelling the calling coroutine stops the read.

## iOS

The iOS distribution is one framework, `NfcDocumentReader.xcframework`, with
the Kotlin library and the gmrtd engine (Go) linked in, and a Swift package on
top of it. Until a release is published, build the framework first and add this
folder as a local package:

```
./gradlew :nfc-document-reader-gmrtd:assembleNfcDocumentReaderReleaseXCFramework
```

That build links `engine-gmrtd/ios/Facade.xcframework`, the Go engine built by
`engine-gmrtd/build-binding-ios.sh` (needs Go and `gomobile`); run the script
first when the folder is missing.

In Xcode, add the folder with *Add Package Dependencies > Add Local* and choose
the `NfcDocumentReader` product. From another package:

```swift
dependencies: [.package(path: "../nfc-document-reader")],   // the identity is the folder name
targets: [.target(name: "App", dependencies: [
    .product(name: "NfcDocumentReader", package: "nfc-document-reader"),
])]
```

For a released version, add the package by repository URL and version. SwiftPM
then downloads the XCFramework attached to that release and checks its
checksum; nothing needs to be built. In Xcode use *Add Package Dependencies*
with the URL, or from another package:

```swift
dependencies: [.package(url: "https://github.com/alvaroq/nfc-document-reader", from: "0.1.0")],
```

The `targets` entry is the same as above. No release exists yet.

Import `NfcDocumentReaderSwift`: it gives the Swift functions of the README and
the whole Kotlin API. `import NfcDocumentReader` alone gives the Kotlin API
only.

The application needs:

- the *Near Field Communication Tag Reading* capability, which adds `TAG` to
  the `com.apple.developer.nfc.readersession.formats` entitlement;
- `NFCReaderUsageDescription` in `Info.plist`;
- `A0000002471001` under
  `com.apple.developer.nfc.readersession.iso7816.select-identifiers` in
  `Info.plist`;
- for `IosPolling.pace` (identity cards that answer no other polling, iOS 16):
  `PACE` in the `com.apple.developer.nfc.readersession.formats` entitlement.

Details of the Swift API:

- `AccessCredential.mrz(text:)`, `.mrz(number:birthDate:expiryDate:)` and
  `.can(_:)` return `nil` for a value of an impossible shape. Build credentials
  with them: the Kotlin initializers (`AccessCredential.Can(number:)`,
  `AccessCredential.MrzKey(...)`) stop the application when a value has an
  impossible shape.
- One call to `read` is one attempt and one system NFC sheet; a failed read is
  a `ReadOutcome.Failure`, never a thrown error. `task.cancel()` closes the
  sheet and sends nothing more to the document.
- `onProgress` is called from the reading thread, not the main one.
- The texts of the sheet are the `SystemPromptMessages` of `ReadOptions`.
- `DataKt.trustAnchorsOf(derCertificates:)` builds trust anchors from `Data`.
- The Kotlin API (`doNewAttempt`, `ReadAttempt.run`, `cancel`) stays available.
- The framework has two slices, iPhone and the Apple silicon simulator: there
  is no Intel simulator slice. The simulator has no NFC.
- The simulator tests of the Swift layer run with `xcodebuild test`: see
  [building.md](building.md).

[The app](../app/README.md) of this repository reads one document on an iPhone
and shows what the library returned.

## Reading the four checks

The result has one entry per check, and no stored verdict:

| Check | What a pass means |
|---|---|
| `dataGroupHashes` | Every file read has the hash stored in the security object. |
| `sodSignature` | The security object is signed by the certificate it carries. |
| `trustChain` | That certificate was issued by a trust anchor **you** supplied. `NOT_AVAILABLE` with the reason `NO_TRUST_ANCHORS` when you supplied none, and with `NO_MATCHING_TRUST_ANCHOR` when none of them carries the name of the issuer: your anchors say nothing about that document. `FAILED` when an anchor carries the issuer's name and the certificate is not signed by it (`MISMATCH`), or the issuer did sign and a certificate of the chain is outside its validity period today (`CERTIFICATE_NOT_VALID`, the case of an expired passport). |
| `chipAuthenticity` | The chip holds the document's private key: it is not a copy. `FAILED` when any mechanism that ran failed, even if another passed. When `NOT_AVAILABLE`, its `reason` is `NOT_SUPPORTED_BY_DOCUMENT` (the document has no copy protection) or `DATA_UNREADABLE` (it could not be checked). |

A check that could not run is `NOT_AVAILABLE`, never `PASSED`. Without trust
anchors, or with an issuer your anchors do not know, `trustChain` is
`NOT_AVAILABLE`: a forged chip signed with a self-made certificate still passes
the first two checks, and gets this same result by naming an issuer you do not
have. Treat `NOT_AVAILABLE` as "not verified", never as "genuine".

`document.verification.isAuthentic()` applies that rule: `true` only when the
four checks passed. A relaxation has a name:
`isAuthentic(AuthenticityPolicy { acceptDocumentsWithoutChipAuthentication = true })`
also accepts a document that has no copy protection, and nothing else.

What each pass does not prove, and what the engines do differently, is in
[SECURITY.md](../SECURITY.md) and [engines.md](engines.md).

What a read returns besides the checks: the MRZ data (DG1), the face image
(DG2), found in both biometric containers, ISO/IEC 19794-5 and ISO/IEC
39794-5, and returned with the container it came from, and, on request through
`ReadOptions.dataGroups`, DG11 and DG12 as raw files (no test covers their
content yet).

## What the library does not do

- It ships no certificates. You supply the country signing (CSCA)
  certificates you trust, as files or through the optional trust-list artifact
  ([trust-anchors.md](trust-anchors.md)).
- It does not decide whether a document is acceptable. Your application does.
- It does not read national eID applications (signature, PIN).
- It does not scan the MRZ with the camera. It has a parser for MRZ text (TD1,
  TD2, TD3) that you can feed from any text recognition.
- It writes no logs and stores nothing. See [SECURITY.md](../SECURITY.md).

## Defaults, and how to relax them

The defaults are the careful ones. Every relaxation is a named option of
`ReadOptions`.

| Rule | Default | Option |
|---|---|---|
| A rejected key is not presented again | 0 retries | `retriesAfterRejectedCredential` |
| A lost connection ends the attempt | 0 retries | `retriesAfterConnectionLoss` |
| BAC after PACE only when PACE failed without rejecting the key | on | `bacFallback` (`NEVER`, `ALWAYS`) |
| Nothing is traced | no sink | `diagnostics`, `traceApdus` |
| Extended-length commands with fallback to short ones | on | `extendedLengthApdus` |
| Data groups read | DG1 and DG2 | `dataGroups` |

Repeated wrong keys make some chips slow down or lock. Leave the first rule
alone unless you know the documents you read.

A chip that offers no PACE is opened with BAC under every `bacFallback` value:
there was no PACE to fall back from.

Extended length cuts the number of commands of a read: on the simulated chip
the engine tests require fewer than a third of the commands of a read with
short ones (`SimulatedChipTest.kt` of the JMRTD engine).
