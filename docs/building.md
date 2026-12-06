# Building and testing

For the rules of a change, the layout and publishing, see
[CONTRIBUTING.md](../CONTRIBUTING.md). Requirements to build from source
(JDK, Go, Android SDK, Xcode) are in the "Requirements" section of
[the detail page](index.html#requirements).

## Build and test

```bash
./gradlew check                                                   # everything that needs no device
./gradlew :nfc-document-reader-gmrtd:connectedAndroidDeviceTest   # gmrtd engine, needs an unlocked emulator or phone
./gradlew :nfc-document-reader-photo:connectedAndroidDeviceTest   # photo decoding, same need
```

`./gradlew check` includes the Go tests of the gmrtd engine, the public API
check, the dependency licence check and the checksum check of the Go binaries.

The Swift layer of the iOS package is tested on the simulator, which has no
NFC (it proves the Swift code and that the framework loads and answers). Run
this from the repository root, with the derived data outside the repository:

```bash
DEV=$(xcrun simctl list devices available | grep -m1 -o "iPhone [^(]*" | sed 's/ *$//')
xcodebuild test -scheme NfcDocumentReader -destination "platform=iOS Simulator,name=$DEV" -derivedDataPath <a folder outside the repository>
```

### The examples of the README

The Kotlin example of the README is compiled in
`app/shared/src/androidMain/.../ReadmeExample.kt`, and the Swift example in
`swift/Tests/NfcDocumentReaderSwiftTests/ReadmeExample.swift`. Each file holds
every line of its example, in order, inside a function that is never called.
A test of `./gradlew check` fails when the README and the file differ
(`ReadmeExampleTest` for Kotlin, the `checkReadmeSwiftExample` task for Swift).
Change the README and the file together. The Swift file compiles with the
simulator tests above.

## The app

[`app`](../app/README.md) is one Compose Multiplatform application for Android
and iOS, with the same screen on both. It takes the library modules from this
build, both engines and the photo artifact on Android.

```bash
./gradlew :app:android:assembleDebug
```

Install `app/android/build/outputs/apk/debug/android-debug.apk` on a phone with
NFC. For an iPhone, open `app/ios/NfcDocumentReaderApp.xcodeproj` (see
[its README](../app/README.md)).

You choose the engine, type the document number and both dates (or the card
access number), press Read and hold the document against the phone. One press
is one attempt. It shows the holder data, the photo and the four checks, and
under them one line without holder data, made for
[the tested-documents table](tested-documents.md). Nothing is logged, stored or
sent, and on Android the screen cannot be captured.

To give the app trust anchors, copy the files written by the `trust-list-cli`
tool ([trust-anchors.md](trust-anchors.md)) to its folder on the phone and open
it again:

```bash
adb push <folder>/. /sdcard/Android/data/io.github.alvaroq.nfcdocumentreader.app/files/trust-anchors/
```

The app is built for both platforms. The reads recorded in the
tested-documents table were made with the earlier sample apps that this app
replaced; the binaries built since have not been run on a device.

## The Go engine and its binaries

The gmrtd engine wraps a Go library. Its binding (`engine-gmrtd/libs`,
`engine-gmrtd/src/androidMain/jniLibs`) is rebuilt with
`engine-gmrtd/build-binding.sh`, which needs Go, `gomobile` and the Android
NDK; the iOS one with `engine-gmrtd/build-binding-ios.sh`. The binaries are
kept in the repository with the checksums of `engine-gmrtd/binaries.sha256`,
which the build verifies.

One rule when working in `engine-gmrtd/go`: do not run `go mod tidy`. It drops
`golang.org/x/mobile` from `go.mod` and `gomobile bind` stops working. After
`build-binding-ios.sh` the next Gradle build notices the new binding by itself.

## The copy of gmrtd

The gmrtd engine does not link upstream gmrtd as published. It links a copy of
gmrtd v1.10.0 kept in `engine-gmrtd/go/third_party/gmrtd`, cut down to the
packages the engine uses, through the `replace` line of
`engine-gmrtd/go/go.mod`. The changes to it and how to see the diff are in
[PATCHES.md](../engine-gmrtd/go/third_party/PATCHES.md). The copy keeps the MIT
licence of gmrtd (`third_party/gmrtd/LICENSE`, listed in
[THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)). The Chip Authentication
change for 3DES is not reported upstream yet; the draft notice is
[gmrtd-chip-authentication-3des.md](upstream/gmrtd-chip-authentication-3des.md).
The copy stays while any of its changes is needed.

The Brainpool curves are this project's own package,
`engine-gmrtd/go/third_party/brainpool`, in place of
`github.com/osanderson/brainpool`, which publishes no licence. The package is
written from RFC 5639 and checked against the key agreement vectors of RFC 7027
and RFC 6932 (224, 256, 384 and 512 bits; the other sizes against a separate
implementation). Its arithmetic is not constant time: it serves the signature
checks and the one-session key agreements of a read, nothing else.
