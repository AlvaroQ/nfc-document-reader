# Security

## What the library handles

Everything read from a document is personal data: the MRZ, the face image,
the raw files and the key that opens the chip.

- **Memory only.** The library stores nothing and sends nothing. The result
  lives as long as your application keeps it.
- **No logs.** The library never writes to a log. A diagnostic trace exists
  only when you pass a sink in `ReadOptions.diagnostics`; its events carry
  step names and status words, not document data.
  To keep that promise the JMRTD engine switches off the `org.jmrtd` and
  `net.sf.scuba` `java.util.logging` loggers for the whole application, before
  every read. Do not set a level on one of their child loggers (for example
  `org.jmrtd.protocol`): that turns its messages back on. The BouncyCastle
  loggers are left alone; they do not report document data.
  One exception, in the optional `nfc-document-reader-photo` artifact only:
  its third-party JPEG 2000 decoder (native OpenJPEG) writes eight fixed
  `I/OpenJPEG` lines to logcat for every image it decodes ("Main header has
  been correctly decoded", tile counters and the like). They hold no document
  or holder data, as seen on two phones, and the library cannot switch them
  off. If your application must write nothing at all, decode the image
  yourself from `FaceImage` instead of using that artifact.
- **The face image is decoded by native code.** The bytes come from the
  chip. `decodeBitmap` reads the size the picture declares first and does
  not decode one above its pixel limit; decode only the image of a read
  whose `dataGroupHashes` passed, and off the main thread.
- **The command trace is personal data.** `ReadOptions.traceApdus` also
  delivers every command and response to your sink. That is the content of
  the document, partly in clear text. It is off by default: do not send it to
  a log or a crash reporter.
- **Memory is not wiped.** Keys and document data stay in memory until your
  application releases the credential and the result, and until the runtime
  collects them. Kotlin and Go strings cannot be overwritten, so the library
  does not claim to erase anything: release what you do not need.
- **Errors carry no data.** A failure is a fixed error kind.
  `ReadError.Unexpected` holds an exception class name or a status word,
  never a message.
- **Credentials do not print.** `toString` of a credential, a face image or
  a result never shows the values.

## What a result proves

Read the four checks in the [README](README.md#what-it-does) one by one.

- Without trust anchors, nothing proves who issued the document.
- The library ships no certificates. Which CSCA certificates you trust, and
  how you obtain and update them, is your decision. It does not check
  revocation lists.
- The optional `nfc-document-reader-trust-list` artifact is the only part that
  makes a network request: an https GET of the master list address you give,
  carrying no document or holder data. It uses a list only after verifying
  its signature and that its signer was issued by a certificate you ship;
  the kept copy is verified again on every load. The https connection is not
  what the list is trusted for: the signature is. A failed download or a
  list that does not verify gives no anchors, never a pass. An earlier
  genuine list put back in its place is accepted while its signer is valid
  (no rollback protection), and no revocation list is read. The date a
  result carries is when the list was downloaded, by the clock of the
  device: it is not when the list was issued, and a wrong clock moves it.
- `trustChain` does not compare countries: a signer certificate issued by
  any anchor you supplied passes, also when that anchor belongs to another
  country than the document. With anchors of several countries, compare the
  issuer's country with the issuing state of the MRZ in your application.
- `VerificationReport.isAuthentic()` is `true` only when the four checks
  passed. A forged chip signed with a self-made certificate passes three of
  them and is `NOT_AVAILABLE` on `trustChain`: never accept a document
  because nothing failed. A relaxation is a named option of
  `AuthenticityPolicy`.
- `chipAuthenticity` `NOT_AVAILABLE` with the reason
  `NOT_SUPPORTED_BY_DOCUMENT` means the document offers no such mechanism: a
  copy of such a chip cannot be told from the original. The signed EF.SOD
  says which key files a document has: when it lists one and the chip does
  not give it, the reason is `DATA_UNREADABLE` (gmrtd, with
  `dataGroupHashes` `FAILED`) or the read fails (JMRTD), never
  `NOT_SUPPORTED_BY_DOCUMENT`. With the reason
  `DATA_UNREADABLE` the check could not be made, which says nothing either
  way. With `NOT_SUPPORTED_BY_ENGINE` (gmrtd, after PACE-CAM alone) a
  mechanism ran and the engine did not verify its key: the chip was not
  checked. The JMRTD engine does not look at PACE-CAM at all, so a document
  whose only mechanism is PACE-CAM reads there as `NOT_SUPPORTED_BY_DOCUMENT`.
  `chipAuthenticity` `PASSED` is worth nothing while `dataGroupHashes` or
  `sodSignature` is `FAILED`. `FAILED` is reported when any mechanism that ran failed, even if
  another one passed. Always read it together with `dataGroupHashes` and
  `sodSignature`: a tampered EF.DG14 or EF.DG15 can make a mechanism
  impossible to run, and it is those two checks that report the tampering.
- The JMRTD engine verifies the first signer of the document only. A
  document with more than one signer is judged by that one.
- A check that passed says nothing about the person holding the document.

## Wrong keys

Some chips slow down or lock after repeated wrong keys. By default one
attempt presents a key once. `bacFallback = ALWAYS` and
`retriesAfterRejectedCredential` present it more than once: use them knowingly.

## Engines

The engines differ in some results for the same document: see
[docs/engines.md](docs/engines.md).

## Binaries in the repository

The Go engine is kept as built binaries. `engine-gmrtd/binaries.sha256`
lists their checksums, and the build refuses to test, publish or assemble
the iOS framework when a binary does not match its line. The list lives
next to the binaries, so it catches an accident, not a deliberate change of
both: the build is not reproducible bit by bit yet.

## Reporting a vulnerability

**Where.** Report it privately, not in a public issue, a discussion or a pull
request. Use the private vulnerability reporting of the repository: the
*Report a vulnerability* button of its Security tab. Do not send
details by any other channel.

**What to include.**

- The artifact and its version (`nfc-document-reader-gmrtd`, `-jmrtd`,
  `-core` and so on), and the engine in use.
- The platform and its version: Android or iOS, the system version and the
  phone model.
- The steps that reproduce it, and what you expected against what happened.
- What an attacker needs (a hostile chip, a network position, a file in the
  application's folder) and what they gain.
- If a simulated chip shows it, the `ChipBehaviour` settings used; the
  `nfc-document-reader-testchip` artifact needs no real document.

**What never to attach.** Data from a real document: no MRZ, no document
number, no photo, no card access number, no raw files, no keys, and no
command trace (`ReadOptions.traceApdus`), which is the content of the
document. Describe the case or use a simulated chip. If a real document is the
only way to show the problem, say so, and the maintainer will ask how to
proceed without it.

**What to expect.** The maintainer reads the report and may ask for more
detail through the same private report. Fixes are prepared in private and
noted in the [changelog](CHANGELOG.md) when released. No response time is
promised. Please do not publish the problem before a fix is available or a
date has been agreed with the maintainer.
