# Consumer app

One Compose Multiplatform app, for Android and iOS, with the same screen on
both. It reads one document with the libraries of this repository and shows
what they returned. It is the way to try the library on a real phone, and the
place where the examples of the main README are compiled.

It depends on the library modules as project dependencies: nothing is taken
from a Maven repository.

## Layout

| Folder | What it is |
|---|---|
| `shared/` | Kotlin Multiplatform module: the screen (Compose), the presentation logic (tested in `commonTest`) and the small platform parts (`androidMain`, `iosMain`). |
| `android/` | The Android application: an activity that hosts the shared screen, the manifest and the packaging rules. |
| `ios/` | The Xcode project: a SwiftUI host that shows the shared view controller. It builds the shared framework through Gradle. |

## What it shows

- The key: document number and both dates, or the six-digit card access number
  (CAN). A typed CAN is used and the other fields are ignored.
- A camera button that fills those three fields from the data page of the
  document (see [Camera reading](#camera-reading)). The typed form is always
  there: the camera is an extra, and a denied permission or a phone without a
  camera leaves the form as it is.
- The engine. Android offers gmrtd and JMRTD. iOS has one engine, gmrtd, and
  offers its two polling modes (ISO 14443 and PACE).
- One read per press of the button, shown as a route of six stations (key,
  document, open, data, photo, verify) with the steps the engine reports as
  they arrive, and a Cancel button. A failure is shown and never retried by the
  app; after a rejected key it leads back to the key, not to a new read.
- The result at a glance: one stamp per check (passed, not checked, failed:
  three different shapes, each with a word) and a verdict (a seal only when the
  document is authentic). Then the holder data and the face image (on the
  screen only) and, under Details, the four checks with their status and reason, `isAuthentic()` under the strict policy
  and under the named relaxation for documents without chip authentication,
  the access protocol and the chip authentication method.
- A failure as a typed message, never a raw exception text.
- Demo mode, for promotional captures, only in debuggable builds (Android debug, Xcode Debug): a long
  press on "Enter the key" offers a scripted read that ends authentic, partial, verification failed, read
  failed or key rejected. It shows the fictional ICAO specimen (Utopia), never touches NFC, and on Android
  lifts the screen-capture block only while the demo is on screen.
- One line for [the tested-documents table](../docs/tested-documents.md). It
  names the engine, the document type and issuing state, the protocol, the
  four results, the photo and the time. It never holds the document number, a
  name, a date, the optional data or the picture.

## Camera reading

The camera reads the two lines at the bottom of the data page and fills the
document number, the date of birth and the date of expiry. The key is accepted
only when the check digits of the library's reader pass and two frames in a row
give the same key, so a blurred or misread frame gives nothing. The shared code
(`MrzScan.kt`, `ScanScreen.kt`) does that with the library's
`accessKeyFromMrzText` and `MrzScanConfirmation`; each platform only gives it
the raw recognised text of every frame.

| | Android | iOS |
|---|---|---|
| Frames | CameraX preview and image analysis, on a background thread, newest frame only | AVFoundation, back wide camera, late frames dropped |
| Text recognition | Google ML Kit text recognition, **bundled** Latin model (`com.google.mlkit:text-recognition`): no model download, no Google Play services | Apple Vision `VNRecognizeTextRequest`, accurate, no language correction |
| Permission | `CAMERA` at run time, `android.hardware.camera` not required | `NSCameraUsageDescription` |

Both have a guide frame and a torch button, and release the camera when the
screen goes away. The iOS camera is written in Swift (`ios/App/MrzCamera.swift`).

**ML Kit terms.** The Android camera reading uses Google ML Kit, which is under
[Google's ML Kit terms](https://developers.google.com/ml-kit/terms), not an
open-source licence, and so are the Google libraries it brings. They bind
whoever builds and distributes this app. They are not part of any published
artifact of this repository, and the licence check of every published module
refuses them: only the check of `app/shared` accepts them (`GOOGLE_PROPRIETARY`
in `buildSrc`). ML Kit also embeds its model in the APK, which makes it much
larger than before the camera was added.

**No network permission.** ML Kit and its transport library declare `INTERNET`
and `ACCESS_NETWORK_STATE` in their own manifests, which the manifest merger
would add to the app. `app/android/src/main/AndroidManifest.xml` removes both
(`tools:node="remove"`), so the merged manifest has only `NFC` and `CAMERA`
(plus an internal permission AndroidX adds, signed by this app's own key). Without
the permission the ML Kit usage reporting cannot be sent. Recognition runs on
the phone with the bundled model.

**Nothing stored or logged.** No frame, no recognised text and no key is
written, logged or sent. Only the text of each frame goes to the shared code,
which holds the last valid key in memory until the screen is left.

## What it never does

- It logs nothing, and it stores nothing: what is read lives in memory, on the
  screen, until the app is left.
- It makes no network request and asks for no network permission: on Android
  the merged manifest declares only `NFC` and `CAMERA` (see below).
- It keeps no camera picture and no recognised text: a frame is analysed and
  dropped, only the confirmed key reaches the form, and leaving the camera
  screen discards what was held.
- It has no analytics and no crash reporting.
- On Android the window cannot be captured (no screenshots, no screen
  recording, no preview in the recent-apps list). iOS offers no equivalent
  switch to an application; the app does not claim one.
- The photo is decoded off the main thread, and an image that declares more
  than four million pixels is not decoded.

## Build and run

You need a JDK 21 and, for iOS, Xcode. From the repository root.

### Android

```bash
./gradlew :app:android:assembleDebug
```

The APK is `app/android/build/outputs/apk/debug/android-debug.apk`. Install it
on a phone with NFC (`adb install -r <apk>` or Android Studio). The application
id is `io.github.alvaroq.nfcdocumentreader.app`.

`assembleRelease` gives an unsigned, shrunk APK; signing it is up to you.
`app/android/proguard-rules.pro` keeps the parts of the engines that are found
by name.

Compose 1.13 asks applications to compile against Android API level 37.1: the
Android Gradle plugin downloads that platform when it is missing.

The JMRTD engine is LGPL. An application that ships it has the obligations
described in [its licensing note](../engine-jmrtd/LICENSING.md).

### iOS

1. Open `app/ios/NfcDocumentReaderApp.xcodeproj`.
2. Give it your team: create `app/ios/Local.xcconfig` with the line
   `DEVELOPMENT_TEAM = <your team identifier>`. Git ignores that file, so the
   team never enters the repository. The bundle identifier is
   `io.github.alvaroq.nfcdocumentreader.app`; the project asks for the *Near
   Field Communication Tag Reading* capability with the `TAG` and `PACE` formats.
3. Run on an iPhone (iOS 16 or later). The simulator has no NFC: the app starts
   there and says NFC is unsupported.

A script phase of the project runs
`./gradlew :app:shared:embedAndSignAppleFrameworkForXcode`, which builds the
Kotlin framework (with the Go engine linked in) and embeds it. From a terminal:

```bash
xcodebuild -project app/ios/NfcDocumentReaderApp.xcodeproj -scheme NfcDocumentReaderApp \
  -destination 'generic/platform=iOS Simulator' -derivedDataPath <a folder outside the repository> build
```

The Go binding (`engine-gmrtd/ios/Facade.xcframework`) is kept in the
repository. Run `engine-gmrtd/build-binding-ios.sh` and
`engine-gmrtd/build-binding.sh` only after changing the Go code.

### Trust anchors

Without trust anchors the trust chain check is `NOT_AVAILABLE`. To give the app
some, write DER certificates with `tools/trust-list-cli` and copy the `.cer`
files:

- Android: `adb push <folder>/. /sdcard/Android/data/io.github.alvaroq.nfcdocumentreader.app/files/trust-anchors/`
- iOS: into a `trust-anchors` folder of the app, with Finder or the Files
  application (file sharing is on).

Open the app again after copying.

### Tests

```bash
./gradlew :app:shared:testAndroidHostTest
```

The presentation tests run on the JVM. A further test checks that
`shared/src/androidMain/.../ReadmeExample.kt` still holds the Kotlin example of
the main README, which that file compiles against the library. The Swift
example of the main README is compiled by the tests of the Swift package and
guarded by `./gradlew check` in the same way.
