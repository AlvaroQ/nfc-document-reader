# Changelog

All notable changes to this project are listed here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project
follows [Semantic Versioning](https://semver.org/). Versions before 1.0.0 may
change the API between minor versions.

## [Unreleased]

## [0.1.0] - not released yet

First version. Nothing is published: the version is set to `0.1.0` in
`gradle.properties` and the library is consumed from this repository.

### Added

- **Artifacts**, one per concern. Pick one engine; the library never picks
  one for you.
  - `nfc-document-reader-core`: the API, the result model and the MRZ parser.
    Apache-2.0, with no copyleft dependency.
  - `nfc-document-reader-gmrtd`: engine built on gmrtd, through a Go library.
    The only engine for iOS, and the default choice.
  - `nfc-document-reader-jmrtd`: engine built on JMRTD. Optional, with LGPL
    obligations for the application that ships it
    ([licensing note](engine-jmrtd/LICENSING.md)).
  - `nfc-document-reader-photo`: optional. Decodes the face image into a
    `Bitmap`, including JPEG 2000, and does not decode a picture above a pixel
    limit.
  - `nfc-document-reader-trust-list`: optional. Downloads a master list you
    name, verifies it and keeps it on the device, to give its certificates as
    trust anchors.
  - `nfc-document-reader-testchip`: a simulated chip with synthetic
    documents, for the tests of applications and engines.
- **Platforms.** Android API 24 or later for core, both engines, photo and
  trust list. iOS 16 or later (device and Apple silicon simulator) for core,
  the gmrtd engine and the trust list. The core also builds for the JVM.
  The JMRTD engine and the photo artifact are Android only.
- **A read** opens the chip with the key printed in the MRZ or with the
  six-digit card access number (CAN), using PACE or BAC, and returns the MRZ
  data (DG1), the face image (DG2) and, on request, DG11 and DG12 as raw files.
  The face image is found in both the ISO/IEC 19794-5 and the ISO/IEC 39794-5
  container. A read is one attempt; a failed read is a `ReadOutcome.Failure`
  with a `ReadError`, not an exception.
- **Four separate checks**, each `PASSED`, `FAILED` or `NOT_AVAILABLE` with a
  reason: `dataGroupHashes`, `sodSignature`, `trustChain` and
  `chipAuthenticity`. A check that could not run is never `PASSED`.
  `VerificationReport.isAuthentic()` is `true` only when all four passed; a
  relaxation has a name, in `AuthenticityPolicy`.
- **Safe defaults.** A rejected key is not presented again, a lost connection
  ends the attempt, nothing is traced, and the library writes no logs and
  stores nothing. Each relaxation is a named option of `ReadOptions`
  (`retriesAfterRejectedCredential`, `retriesAfterConnectionLoss`,
  `bacFallback`, `extendedLengthApdus`, `diagnostics`, `traceApdus`).
- **Trust anchors.** The library ships no certificates. They come from
  certificates you supply, from the trust-list artifact, or from the
  `trust-list-cli` tool in `tools/`, which verifies a master list and writes
  its certificates as DER files.
- **Swift package** (`Package.swift`, product `NfcDocumentReader`): the
  XCFramework with the Kotlin library and the gmrtd engine, and a small Swift
  layer (`NfcDocumentReaderSwift`) with `DocumentReader.gmrtd()`, `read` and
  builders for credentials. A checkout uses the XCFramework built
  locally; a released version downloads the archive of that release and
  checks it against the checksum in `Package.swift`.
- **Simulated chip** with real cryptography and hostile behaviours, in
  `ChipBehaviour`: a wrong key status, a wrong password status, removal of the
  document after a number of commands, refusal of extended-length commands, a
  PACE setup failure, a bad Active Authentication signature, hidden files that
  the signed security object lists, and a chip that answers Chip
  Authentication without changing its keys.
- **Consumer app** in `app/`: one Compose Multiplatform application for
  Android and iOS, with the same screen on both. It shows what a read returned
  and the four checks.
- **Build checks.** `checkDependencyLicenses` fails the build for a
  dependency that is not in `gradle/license-allowlist.txt` or has a licence
  the module does not accept. `verifyGoBinaries` fails when a Go binary does
  not match `engine-gmrtd/binaries.sha256`.
- **Publication, prepared and not run.** Every artifact carries its sources,
  its API documentation and the project metadata, and is signed when a key is
  given; `verifyPublication` fails when a file or a field is missing.
- **Licence texts** of the third-party components that ship in a binary, in
  `licenses/`, indexed by [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

### Known limits

The limits of this version are listed where they apply, not repeated here:

- [SECURITY.md](SECURITY.md): what a result proves and does not prove, what
  is kept in memory, and how to report a vulnerability.
- [docs/engines.md](docs/engines.md): where the two engines give different
  results for the same document.
