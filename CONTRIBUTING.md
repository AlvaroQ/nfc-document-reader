# Contributing

## Before a change is accepted

```bash
./gradlew check
./gradlew :nfc-document-reader-gmrtd:connectedAndroidDeviceTest   # when the gmrtd engine or the simulated chip changes
./gradlew :nfc-document-reader-photo:connectedAndroidDeviceTest   # when photo decoding changes
./gradlew :nfc-document-reader-trust-list-cli:test                 # the trust-anchor tool alone (also part of check)
```

`check` runs the tests, the public API comparison and the dependency licence
check. It also runs `go test` on the Go facade, the curves package and the
gmrtd copy (`:nfc-document-reader-gmrtd:goTest`), so it needs Go on the
`PATH`, in the version `engine-gmrtd/go/go.mod` names.

`check` also compares the Go binding binaries kept in `engine-gmrtd` with
`engine-gmrtd/binaries.sha256` (`:nfc-document-reader-gmrtd:verifyGoBinaries`).
After a change to the Go code, rebuild them with `build-binding.sh` and
`build-binding-ios.sh`: both rewrite that list. They build from a copy of
`engine-gmrtd/go` at a fixed path, because Go records the directory of local
modules in the binary: check with `strings` that no home directory is in a
binary you are about to keep. The same task runs before a publication and
before the iOS framework is assembled.

## Rules

- **No real document data, ever.** No captures, recorded sessions, photos,
  MRZ lines or keys of a real document, in code, tests, issues or pull
  requests. Test data is synthetic or the ICAO 9303 specimen.
- **A wrong key is never tried on a real chip by a test or a script.**
- **The public API is compared on every build.** After an intended change,
  run `./gradlew updateKotlinAbi` and include the changed `api/` files.
- **The core takes no copyleft dependency.** `checkDependencyLicenses`
  enforces it.
- **A behaviour of one engine is tested on both.** The two
  `SimulatedChipTest` files hold the same scenarios; a difference between
  engines is written down in `docs/engines.md` and pinned by a test.
- **Nothing in the library logs.** Diagnostics go to the sink the integrator
  supplies, without document data.
- **No certificates in the repository.**

## Publishing

Nothing in this repository publishes by itself: there is no remote repository,
no credential and no upload step. A build only writes publications to Maven
local or to a directory inside `build/`. Where and how to upload is a separate
decision of the maintainer.

Every published module (`core`, `engine-gmrtd`, `engine-jmrtd`, `photo`,
`trust-list`, `test-chip`) gets the same conventions from
`buildSrc/src/main/kotlin/Publishing.kt`: POM metadata (name, description,
licence, developer, SCM), a sources artifact, and a javadoc artifact that holds
the API documentation generated from the KDoc with Dokka. The version is
`VERSION` in `gradle.properties`.

```bash
# What a release would contain, in build/verifyPublication/repo, with every file checked
./gradlew verifyPublication

# A local publication, unsigned, in a scratch Maven repository
./gradlew publishToMavenLocal -Dmaven.repo.local=/tmp/scratch-m2
```

`verifyPublication` fails when a file is missing for any module (POM, Gradle
module metadata, main artifact, sources, javadoc, and signatures when a key is
given) or when a POM lacks one of its metadata fields. It assembles the iOS
artifacts too, so it needs macOS and is not part of `check`.

Signing uses the Gradle `signing` plugin and only a key passed as Gradle
properties, never a file in the repository:

| Property | Value |
|---|---|
| `signingInMemoryKey` | ASCII-armoured private key |
| `signingInMemoryKeyPassword` | its password (empty if it has none) |

A CI passes them as `ORG_GRADLE_PROJECT_signingInMemoryKey` and
`ORG_GRADLE_PROJECT_signingInMemoryKeyPassword` environment variables. With a
key, each publication gets an `.asc` signature for every file. Without one, a
local publication works and is unsigned. Add `--no-configuration-cache` when a
real key is used, so the key is not kept in the configuration cache entry.

For a release, pass `-Prelease=true`: every publish task then runs
`checkReleaseReady` first, which fails when no key is given or when the version
ends in `-SNAPSHOT`, so an unsigned release cannot happen by accident.

### Swift package

`Package.swift` serves two cases without editing: in a checkout that has the
locally built XCFramework it uses that (`xcodebuild test -scheme
NfcDocumentReader` works right after the Gradle build); in any other case
(a package added by URL, where `build/` does not exist) SwiftPM downloads
`NfcDocumentReader.xcframework.zip` from the release tagged with `version` and
checks it against `checksum`. `NFC_DOCUMENT_READER_REMOTE=1` forces the remote
case in a checkout. `./gradlew check` fails when `version` differs from
`VERSION` in `gradle.properties` (`checkSwiftPackageVersion`).

The Go part of the XCFramework is not reproducible bit by bit, so the checksum
only holds for the exact archive that gets uploaded. Build once and upload that
same file:

1. Set `VERSION` in `gradle.properties` and `version` in `Package.swift` to the
   release version, with no suffix.
2. Run `./gradlew archiveSwiftPackage`. It builds the release XCFramework,
   zips it deterministically to `build/swift-package/NfcDocumentReader.xcframework.zip`
   and writes its checksum into `Package.swift`. It uploads nothing.
3. Commit the updated `Package.swift`. `./gradlew verifySwiftPackageChecksum`
   confirms the checksum still matches the archive built from the current
   XCFramework (not part of `check`, because it needs that build).
4. Tag the commit with the plain version (for example `0.1.0`, no `v`).
5. Attach that same `build/swift-package/NfcDocumentReader.xcframework.zip` to
   the release of that tag. Do not rebuild in between: a new build gives a new
   checksum.

## Layout

| Folder | Content |
|---|---|
| `core` | Public API, MRZ parser, attempt and retry logic, engine interfaces |
| `engine-gmrtd` | Android engine on gmrtd: Go facade (`go/facade`), binding script, Kotlin adapter |
| `engine-jmrtd` | Android engine on JMRTD |
| `photo` | Optional face image decoding (JPEG, JPEG 2000) |
| `trust-list` | Optional trust anchors from a master list downloaded and verified on the device |
| `test-chip` | Simulated chip and synthetic documents |
| `tools/trust-list-cli` | Command-line tool: master list to trust anchor files |
| `app` | One Compose Multiplatform application (Android, iOS) that consumes the modules of this build |
