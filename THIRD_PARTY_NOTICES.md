# Third-party components

Listed per artifact. Versions are the ones in `gradle/libs.versions.toml` and
`engine-gmrtd/go/go.mod`. The full text of each licence is in
[`licenses/`](licenses); the last column says which file covers the component.
The copyright lines are the ones the licence texts carry. This project's own
code is Apache-2.0 (see [LICENSE](LICENSE) and [NOTICE](NOTICE)); the text in
`licenses/Apache-2.0.txt` is the same text.

The consumer app under `app/` is not a published artifact: the Compose and
AndroidX libraries it uses are Apache-2.0 and have no text here. Its Android
camera reading also uses Google ML Kit (bundled text recognition) and the
Google libraries it brings, under Google's own terms
(<https://developers.google.com/ml-kit/terms>), not an open-source licence:
they are not part of any published artifact, and they bind whoever builds and
distributes the app.

## nfc-document-reader-core

| Component | Licence | Copyright line | File |
|---|---|---|---|
| Kotlin standard library 2.4.20 | Apache-2.0 | none in the licence text | [Apache-2.0.txt](licenses/Apache-2.0.txt) |
| kotlinx.coroutines 1.11.0 | Apache-2.0 | none in the licence text | [Apache-2.0.txt](licenses/Apache-2.0.txt) |

The other artifacts also depend on the Kotlin standard library.

## nfc-document-reader-gmrtd

Compiled into the native library `libgojni.so` (Android, three ABIs) and into
the iOS framework. The list is what `go version -m` reports for the Android
libraries; the iOS libraries carry the same packages.

| Component | Licence | Copyright line | File |
|---|---|---|---|
| `github.com/gmrtd/gmrtd` v1.10.0, patched copy in `engine-gmrtd/go/third_party/gmrtd` (changes: `engine-gmrtd/go/third_party/PATCHES.md`) | MIT | Copyright (c) 2024 gmrtd | [MIT-gmrtd.txt](licenses/MIT-gmrtd.txt) |
| `github.com/aead/cmac` v0.0.0-20160719120800-7af84192f0b1 | MIT | Copyright (c) 2016 Andreas Auernhammer | [MIT-aead-cmac.txt](licenses/MIT-aead-cmac.txt) |
| `github.com/fxamacker/cbor/v2` v2.10.0 | MIT | Copyright (c) 2019-present Faye Amacker | [MIT-fxamacker-cbor.txt](licenses/MIT-fxamacker-cbor.txt) |
| `github.com/x448/float16` v0.8.4 | MIT | Copyright (c) 2019 Montgomery Edwards⁴⁴⁸ and Faye Amacker | [MIT-x448-float16.txt](licenses/MIT-x448-float16.txt) |
| Go runtime and standard library (Go 1.27.3), including the `golang.org/x` packages the standard library vendors | BSD-3-Clause | Copyright 2009 The Go Authors | [BSD-3-Clause-Go.txt](licenses/BSD-3-Clause-Go.txt) |
| `golang.org/x/mobile` v0.0.0-20260811152309-903fc839b21d | BSD-3-Clause | Copyright 2009 The Go Authors | [BSD-3-Clause-Go.txt](licenses/BSD-3-Clause-Go.txt) |

The text of the Go licence and the one of `golang.org/x/mobile` are
byte-identical. `golang.org/x/mod`, `golang.org/x/sync` and `golang.org/x/tools`
appear in `go.mod` as requirements of the build tools; they are not linked
into the binaries.

The Brainpool curves (RFC 5639) that gmrtd needs come from this project's own
package, `engine-gmrtd/go/third_party/brainpool`, under the licence of this
project (Apache-2.0). It replaces `github.com/osanderson/brainpool`, which
publishes no licence and is no longer linked or downloaded.

The copy of gmrtd keeps the sample images under `document/*/test_data`, which
only its tests read. They are not part of any artifact.

The Java classes `engine-gmrtd/libs/gmrtd-facade.jar` (the generated binding
and the `go.Seq` runtime of gomobile) come from the same build and are covered
by the rows above.

## nfc-document-reader-jmrtd

| Component | Licence | Copyright line | File |
|---|---|---|---|
| `org.jmrtd:jmrtd` 0.8.10 | LGPL-3.0-or-later | none in the licence text | [LGPL-3.0.txt](licenses/LGPL-3.0.txt) and [GPL-3.0.txt](licenses/GPL-3.0.txt) |
| `net.sf.scuba:scuba-smartcards` 0.1.0 | LGPL-3.0-or-later | none in the licence text | [LGPL-3.0.txt](licenses/LGPL-3.0.txt) and [GPL-3.0.txt](licenses/GPL-3.0.txt) |
| `org.ejbca.cvc:cert-cvc` 1.4.13 | LGPL-2.1 | none in the licence text | [LGPL-2.1.txt](licenses/LGPL-2.1.txt) |
| Bouncy Castle (`bcprov-jdk18on`, `bcpkix-jdk18on`, `bcutil-jdk18on`) 1.87 | MIT | Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc. | [MIT-Bouncy-Castle.txt](licenses/MIT-Bouncy-Castle.txt) |

The LGPL-3.0 is written as additional permissions on top of the GPL-3.0, so
both texts are included. See [engine-jmrtd/LICENSING.md](engine-jmrtd/LICENSING.md)
for what an application that ships this artifact has to do.

## nfc-document-reader-photo

| Component | Licence | Copyright line | File |
|---|---|---|---|
| `io.github.michaldvorak-gemalto:jp2-android` 1.1.0 (JP2ForAndroid) | BSD-2-Clause | Copyright (c) 2018 Gemalto s.r.o. | [BSD-2-Clause-JP2ForAndroid.txt](licenses/BSD-2-Clause-JP2ForAndroid.txt) |
| OpenJPEG, compiled into `libopenjpeg.so` of that library | BSD-2-Clause | Copyright (c) 2002-2014 Universite catholique de Louvain (UCL), Belgium, and the other holders listed in the file | [BSD-2-Clause-OpenJPEG.txt](licenses/BSD-2-Clause-OpenJPEG.txt) |
| `androidx.annotation:annotation` | Apache-2.0 | none in the licence text | [Apache-2.0.txt](licenses/Apache-2.0.txt) |

The published library carries no licence file inside its archive. The text of
`BSD-2-Clause-OpenJPEG.txt` is the licence file of the OpenJPEG 2.5.4
distribution, the version this project states for the decoder; the OpenJPEG
version inside the binary was not checked. The text of
`BSD-2-Clause-JP2ForAndroid.txt` is the `LICENSE` file of the JP2ForAndroid
repository its POM names.

## nfc-document-reader-trust-list

| Component | Licence | Copyright line | File |
|---|---|---|---|
| Bouncy Castle (`bcprov-jdk18on`, `bcpkix-jdk18on`) 1.87, Android only | MIT | Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc. | [MIT-Bouncy-Castle.txt](licenses/MIT-Bouncy-Castle.txt) |

The iOS side has no dependency of its own: master lists are verified by the
gmrtd engine.

## nfc-document-reader-testchip (tests only)

| Component | Licence | Copyright line | File |
|---|---|---|---|
| Bouncy Castle | MIT | Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc. | [MIT-Bouncy-Castle.txt](licenses/MIT-Bouncy-Castle.txt) |

## Binaries kept in the repository

| Binary | What it holds |
|---|---|
| `engine-gmrtd/src/androidMain/jniLibs/*/libgojni.so`, `engine-gmrtd/ios/Facade.xcframework` | The components of `nfc-document-reader-gmrtd` above. Their checksums are in `engine-gmrtd/binaries.sha256`. |
| `engine-gmrtd/libs/gmrtd-facade.jar` | The generated Java binding of that engine, see above. |
| `gradle/wrapper/gradle-wrapper.jar` | The Gradle wrapper, a build tool (Apache-2.0). It is not part of any artifact. |

## Licence files

| File | Licence | Copied from |
|---|---|---|
| `Apache-2.0.txt` | Apache License 2.0 | `LICENSE` of this repository |
| `BSD-3-Clause-Go.txt` | BSD-3-Clause (The Go Authors) | `LICENSE` of the Go 1.27.3 installation, and of `golang.org/x/mobile` |
| `BSD-2-Clause-OpenJPEG.txt` | BSD-2-Clause (OpenJPEG) | `LICENSE` of the OpenJPEG 2.5.4 distribution |
| `MIT-gmrtd.txt` | MIT | `engine-gmrtd/go/third_party/gmrtd/LICENSE` |
| `MIT-aead-cmac.txt`, `MIT-fxamacker-cbor.txt`, `MIT-x448-float16.txt` | MIT | `LICENSE` of each Go module, from the Go module cache |
| `MIT-Bouncy-Castle.txt` | MIT | `META-INF/LICENSE.md` of `bcprov-jdk18on` 1.87 (the same file is in `bcpkix-jdk18on` and `bcutil-jdk18on`) |
| `BSD-2-Clause-JP2ForAndroid.txt` | BSD-2-Clause (JP2ForAndroid) | `LICENSE` of the JP2ForAndroid repository (the published archive carries none) |
| `LGPL-3.0.txt`, `GPL-3.0.txt` | GNU licences | The texts published by the Free Software Foundation (the JMRTD artifacts carry none) |
| `LGPL-2.1.txt` | GNU licence | Unmodified licence file of another package (gnutls 3.8.13), because the artifact carries no text. It was not compared with the original of the Free Software Foundation |
