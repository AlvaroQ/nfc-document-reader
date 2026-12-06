# nfc-document-reader

[![Check](https://github.com/alvaroq/nfc-document-reader/actions/workflows/check.yml/badge.svg)](https://github.com/alvaroq/nfc-document-reader/actions/workflows/check.yml)
[![Licence: Apache-2.0](https://img.shields.io/badge/licence-Apache--2.0-blue.svg)](LICENSE)
![Platforms: Android | iOS](https://img.shields.io/badge/platforms-Android%20%7C%20iOS-lightgrey.svg)
![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF.svg?logo=kotlin&logoColor=white)

A Kotlin Multiplatform library that reads the chip of ICAO 9303 travel
documents (electronic passports and identity cards) over NFC on Android and
iOS, and reports separately what it could verify about the document.

<table>
  <tr>
    <td align="center"><img src="docs/images/1-scan.png" width="230" alt="The key screen: the camera fills the document number and dates from the data page"></td>
    <td align="center"><img src="docs/images/read-demo.gif" width="230" alt="A whole read in the demo app, from the key to the result"></td>
    <td align="center"><img src="docs/images/4-honest.png" width="230" alt="A partial result: the issuer was not checked, and is shown as not checked"></td>
  </tr>
  <tr>
    <td align="center"><sub>The camera fills the key</sub></td>
    <td align="center"><sub>A whole read, key to result</sub></td>
    <td align="center"><sub>Not checked is never passed</sub></td>
  </tr>
</table>

<sub>Screens of the demo app in [`app/`](app/README.md), in its demo mode with a
fictitious document: no real document data is shown.</sub>

## Why this library

- **Honest results.** Each check is reported on its own; a check that could not
  run is `NOT_AVAILABLE`, never `PASSED`.
- **One API, two platforms.** The same Kotlin model on Android and iOS, with a
  Swift layer on top.
- **Private by default.** Nothing is logged, stored or sent; one tap is one
  attempt, and a rejected key is never presented again.
- **Tested against a hostile chip.** A simulated chip with real cryptography
  covers what one real passport cannot.

> **Status: version 0.1.0, consumed from source.** There is no Maven or Swift
> release: build it from this repository, see
> [Installation from source](#installation-from-source). It has read one type of real document: a Spanish passport
> (TD3, issued 2015), on two Android phones and an iPhone; the
> [table of tested documents](docs/tested-documents.md) records each read. The
> current binaries have read it on Android with both engines and on the iPhone.
> Everything else is covered by a simulated chip.

Details, figures and the limits of each claim are on
[the detail page](https://alvaroq.github.io/nfc-document-reader/) (the file
[docs/index.html](docs/index.html) in this checkout).

## What it does

- One Kotlin API for Android and iOS, with a Swift layer for iOS.
- Opens the chip with the key printed in the machine readable zone (MRZ) or
  with the six-digit card access number (CAN), using PACE or BAC.
- Reads the MRZ data (DG1) and the face image (DG2). Only the data groups you
  ask for cross the radio, plus the two key files DG14 and DG15.
- Gives one result per check and stores no verdict. A check that could not run
  is `NOT_AVAILABLE`, never `PASSED`:

| Check | What a pass means |
|---|---|
| `dataGroupHashes` | Every file read has the hash stored in the security object. |
| `sodSignature` | The security object is signed by the certificate it carries. |
| `trustChain` | That certificate was issued by a trust anchor **you** supplied. |
| `chipAuthenticity` | The chip holds the document's private key: it is not a copy. |

- `isAuthentic()` is strict: `true` only when the four checks passed. A
  relaxation has a name (`AuthenticityPolicy`).
- Careful defaults: one tap is one attempt, a rejected key is not presented
  again, nothing is logged, stored or sent. The only artifact that makes a
  network request is the optional trust-list one.
- Two engines: gmrtd (Android and iOS, MIT) and JMRTD (Android, LGPL). You pick
  one; see [engines](docs/engines.md).
- The tests use a simulated chip with real cryptography and hostile behaviours.
  `./gradlew check` runs them, with the Go tests.

## How a read works

```mermaid
flowchart TD
    A["The app gets the access key<br/>MRZ data or the six-digit CAN"] --> B["The app creates an attempt<br/>one attempt is one read"]
    B --> C["The holder presents the document"]
    C --> D["Access: PACE, or BAC when the chip offers no PACE<br/>or PACE fails without rejecting the key"]
    D -->|key rejected| E["The read ends with an error<br/>no automatic retry"]
    D --> F["Reading: EF.SOD, the data groups asked for,<br/>DG14 and DG15"]
    F --> G["Checks: hashes, signature,<br/>trust chain, chip authenticity"]
    G --> H["The app receives Success with the data and the checks,<br/>or Failure with a typed error"]
```

## Installation from source

Clone the repository; the build needs the tools listed in
[docs/building.md](docs/building.md).

```bash
git clone https://github.com/alvaroq/nfc-document-reader.git
cd nfc-document-reader
```

**Android.** Publish the artifacts to your local Maven repository, then
depend on them from your application:

```bash
./gradlew publishToMavenLocal
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement { repositories { mavenLocal(); google(); mavenCentral() } }

// app/build.gradle.kts: core plus one engine
dependencies {
    implementation("io.github.alvaroq:nfc-document-reader-core:0.1.0")
    implementation("io.github.alvaroq:nfc-document-reader-gmrtd:0.1.0") // or -jmrtd
}
```

**iOS.** Build the XCFramework, then add the cloned folder in Xcode with
*Add Package Dependencies > Add Local*:

```bash
./gradlew :nfc-document-reader-gmrtd:assembleNfcDocumentReaderReleaseXCFramework
```

The Go engine for iOS, the optional artifacts and the entitlements are in
[docs/usage.md](docs/usage.md).

## Use (Android)

```kotlin
// Once per activity: the reader owns the NFC reader mode of that activity.
val reader = GmrtdDocumentReader(activity)   // or JmrtdDocumentReader(activity)

// Optional: keep listening while the screen is visible, so a document placed
// early is used. Close the handle when the screen goes away.
val listening = reader.keepListening()

// One tap is one attempt. An attempt runs once.
val attempt = reader.newAttempt(
    AccessCredential.MrzKey(documentNumber, dateOfBirth, dateOfExpiry), // dates as yyMMdd
    ReadOptions { trustAnchors = TrustAnchors.Certificates(cscaCertificatesInDer) },
)

when (val outcome = attempt.run { progress -> /* show it */ }) {
    is ReadOutcome.Success -> {
        val document = outcome.result
        document.mrz              // parsed DG1
        document.faceImage        // bytes as stored in the chip, with their format
        document.verification     // the four checks above
        if (document.verification.isAuthentic()) { /* the four passed */ }
        // Needs nfc-document-reader-photo. Off the main thread; null when not decodable or too large.
        document.faceImage?.decodeBitmap()
    }
    is ReadOutcome.Failure -> when (outcome.error) {
        ReadError.CredentialRejected -> { /* wrong key: ask for it again, do not retry it */ }
        ReadError.ConnectionLost -> { /* the document moved */ }
        else -> { /* see ReadError */ }
    }
}
```

`run` never throws for a failed read. The artifacts, the Gradle setup and the
options are in [docs/usage.md](docs/usage.md).

## Use (iOS)

```swift
import NfcDocumentReaderSwift

let reader = DocumentReader.gmrtd()
guard let key = AccessCredential.mrz(text: mrzLines) else { return }
// or AccessCredential.can("123456"), or .mrz(number:birthDate:expiryDate:)

let task = Task { @MainActor in
    switch await reader.read(with: key, onProgress: { progress in /* reading thread */ }) {
    case let success as ReadOutcome.Success:
        let photo = success.result.faceImage?.data()   // Data, as stored in the document
    case let failure as ReadOutcome.Failure:
        break                                           // failure.error is a ReadError
    default:
        break
    }
}
// task.cancel() closes the system sheet and sends nothing more to the document.
```

One call to `read` is one attempt and one system NFC sheet; a failed read is a
`ReadOutcome.Failure`, never a thrown error. Adding the package, the
entitlements and the rest of the Swift API are in
[docs/usage.md](docs/usage.md#ios).

## Requirements

| | Android | iOS |
|---|---|---|
| Minimum version | API 24 | iOS 16 |
| Hardware | A phone with NFC | An iPhone with NFC; the simulator has no NFC |
| Declarations | `android.permission.NFC` in the application manifest | The *Near Field Communication Tag Reading* capability, `NFCReaderUsageDescription` and the ISO 7816 identifier `A0000002471001` |
| Build of the application | Kotlin compiler 2.3 or later (by Kotlin's compatibility rule; only 2.4 is tested) | Xcode and Swift Package Manager |
| Engines | gmrtd, JMRTD | gmrtd |

The application must declare the `android.permission.NFC` permission in its
manifest; no library module declares it. Declaring the `android.hardware.nfc`
feature is the application's choice. The iOS entries are written out in
[docs/usage.md](docs/usage.md#ios). To build the library from source, see
[docs/building.md](docs/building.md) and the
[requirements](docs/index.html#requirements) on the detail page.

## Limits

- Tested on one document type only. Identity cards (TD1, TD2), a CAN against a
  real chip, a second country and a trust chain that passes on a real document
  have not been tested.
- Spanish passports issued since November 2025 are not covered: for them the
  issuer check reports `NOT_AVAILABLE`.
- The library ships no certificates. Without trust anchors, or with an issuer
  your anchors do not know, `trustChain` is `NOT_AVAILABLE`: treat it as "not
  verified". See [trust anchors](docs/trust-anchors.md).
- It does not decide whether a document is acceptable, does not compare the
  issuer's country with the document's, does not read certificate revocation
  lists, does not compare the face image with a person, does not read national
  eID applications, and does not scan the MRZ with a camera (the app in `app/` does).
- Keys and document data stay in memory until your application releases them;
  the library does not erase them.
- The JMRTD engine verifies only the first signer and does not report PACE-CAM.
- The gmrtd engine adds a native Go library per Android architecture; sizes are
  on the detail page.
- Consumed from source: there is no Maven repository or Swift release yet.

More on each point: [SECURITY.md](SECURITY.md), [engines](docs/engines.md),
[tested documents](docs/tested-documents.md).

## More documentation

| Page | What it holds |
|---|---|
| [Detail page](docs/index.html) | What it is, the flow, modules, requirements, licences, tests, size, limits |
| [Usage](docs/usage.md) | Artifacts, Android and iOS setup, reading the checks, defaults and how to relax them |
| [Trust anchors](docs/trust-anchors.md) | The command-line tool and the master list on the device; [dates to watch](docs/trust-anchor-expiry.md) |
| [Building and testing](docs/building.md) | `./gradlew check`, the app, the Go binaries, the copy of gmrtd |
| [Engines](docs/engines.md) | Which engine to take and where they differ |
| [Tested documents](docs/tested-documents.md) | The reads on real documents and what only the simulated chip covers |
| [The app](app/README.md) | The Compose Multiplatform app for Android and iOS |
| [SECURITY.md](SECURITY.md) | What a result proves, what is kept in memory, how to report a vulnerability |
| [CHANGELOG.md](CHANGELOG.md), [CONTRIBUTING.md](CONTRIBUTING.md) | Changes and how to contribute |

## Licence

Apache-2.0 for the code of this library: see [LICENSE](LICENSE) and
[NOTICE](NOTICE). Dependencies keep their own licences, with their texts in
[`licenses/`](licenses): see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
The JMRTD engine brings LGPL obligations:
[its licensing note](engine-jmrtd/LICENSING.md).
