# Engines

## Which one

**gmrtd is the default engine**: the one the README, the app and new
integrations start from. Reasons:

- It is the only engine for iOS, so one engine covers both platforms.
- On the same real passport it returned the same result as JMRTD on two
  Android phones, after the Chip Authentication fix described in
  [PATCHES.md](../engine-gmrtd/go/third_party/PATCHES.md). It also read that passport on an iPhone, where
  JMRTD does not exist.
- Its licence is MIT; JMRTD brings LGPL obligations.

Choose JMRTD on Android when one of these matters more:

- Chip Authentication must run even when Active Authentication passed (first
  row below).
- A face image that gmrtd cannot parse must not fail the whole read (last
  paragraph of this page).
- You want engine tests that run on the build machine.

"Default" is a recommendation. No code selects an engine: the application
adds one engine artifact and constructs its reader.

## Differences

Both Android engines have the same scenarios against the simulated chip in
their `SimulatedChipTest`. They differ in these points, each one pinned by a
test there.

| Point | `gmrtd` | `jmrtd` |
|---|---|---|
| Document offers Chip Authentication and Active Authentication | Runs Active Authentication, and skips Chip Authentication once it passes. Reports `ACTIVE_AUTHENTICATION`. | Runs both. Reports `CHIP_AUTHENTICATION`. |
| Document read with PACE-CAM | PACE-CAM alone never makes `chipAuthenticity` `PASSED`: the engine does not verify the file its key comes from. Chip Authentication runs after it and decides (or Active Authentication, when it passed). With neither, `chipAuthenticity` is `NOT_AVAILABLE` with `NOT_SUPPORTED_BY_ENGINE` and the method is `PACE_CAM`. | Does not treat PACE-CAM as a chip check and never reports `PACE_CAM`. Chip Authentication and Active Authentication decide; a document whose only mechanism is PACE-CAM is `NOT_AVAILABLE` with `NOT_SUPPORTED_BY_DOCUMENT`, as if it had no protection against copies. |
| Signers of the document | Verifies the signers gmrtd finds in EF.SOD. | Verifies the first signer only; a further signer is not looked at. |
| A file the signed EF.SOD lists, that the read asked for and the chip answers "file not found" for | The read ends with what was given. `dataGroupHashes` is `FAILED`. When the file is EF.DG14 or EF.DG15 and no mechanism ran with the other one, `chipAuthenticity` is `NOT_AVAILABLE` with `DATA_UNREADABLE`, never `NOT_SUPPORTED_BY_DOCUMENT`. | The read fails with `DocumentUnsupported`. |
| Signer certificate outside its validity period today, valid when the document was signed (an expired passport) | `sodSignature` is `PASSED`; `trustChain` is `FAILED` with `CERTIFICATE_NOT_VALID`, said only after the issuer signature held. | `sodSignature` is `PASSED`; `trustChain` is `FAILED` with `CERTIFICATE_NOT_VALID`, said only after the issuer signature held. |
| Signer certificate outside its validity period at the signing time the document states | `sodSignature` is `NOT_AVAILABLE` (the engine refuses the certificate before the signature); `trustChain` is `FAILED` with `MISMATCH`: nothing vouches for that certificate. | No signing time is read: as the row above. |
| Issuer of the signer certificate looked up among the anchors | By name for the `NO_MATCHING_TRUST_ANCHOR` answer, by key identifier for the verification itself: a signer certificate without an authority key identifier, or whose identifier differs from the subject key identifier of its issuer, is `FAILED` with `MISMATCH` although the issuer is among the anchors (read in the gmrtd code, not pinned by a test). | By name, then by signature. Key identifiers are not used. |
| Default `bacFallback` after a PACE failure that is not a rejection | A second pass from the start, without PACE. | BAC in the same session. |
| Extended length | Asks for 4096 bytes per command. | Uses the extended transceive length of JMRTD. |
| Where the tests run | The Go facade runs against the simulated chip inside `./gradlew check`. The Kotlin adapter tests need an emulator or phone (native code). | On the build machine. |
| Licence | MIT. | LGPL. |

Both engines ask the chip only for the data groups in `ReadOptions.dataGroups`
and for EF.DG14 and EF.DG15, which hold the keys of the chip; no other data
group crosses the radio. Both read them under the keys of PACE or BAC, before
the chip is authenticated: Chip Authentication never protects a read. Its
keys are used for one command, sent after the key agreement, whose answer
only verifies under them: that answer is the proof, and without it
`chipAuthenticity` is `FAILED`.

Both engines report `chipAuthenticity` as `FAILED` when any mechanism that
ran failed, even if another one passed; `chipAuthenticationMethod` then names
the one that failed. A mechanism that an engine never runs (first row) cannot
fail there, so the two engines can still disagree on the same document.

When `chipAuthenticity` is `NOT_AVAILABLE`, both engines give the reason:
`NOT_SUPPORTED_BY_DOCUMENT` when the document offers no Chip Authentication,
PACE-CAM or Active Authentication, and `DATA_UNREADABLE` when it could not be
checked. gmrtd also gives `NOT_SUPPORTED_BY_ENGINE` when PACE-CAM passed and
no other mechanism did: the chip was not checked, which is neither a pass nor
a document without protection. JMRTD gives `DATA_UNREADABLE` for an EF.DG14 that does not parse.
gmrtd stops the whole read with an error for such a file; it gives
`DATA_UNREADABLE` when EF.SOD lists EF.DG14 or EF.DG15 and the chip did not
give it (see the table).

A mechanism the library could not run is not a failure: an Active
Authentication key that does not parse or uses an algorithm the engine does
not support, or Chip Authentication parameters it cannot use. If another
mechanism passed, the chip is `PASSED`; with none, `chipAuthenticity` is
`NOT_AVAILABLE` with `DATA_UNREADABLE` (or `NOT_SUPPORTED_BY_ENGINE` after a
passed PACE-CAM, see the table). gmrtd tells these cases apart by the
text of its errors; a text it does not know counts as `FAILED`. gmrtd does
not implement Chip Authentication over Diffie-Hellman keys (it does over
elliptic curves): such a document is in this case.

Read `chipAuthenticity` together with `dataGroupHashes` and `sodSignature`:
the keys and parameters come from EF.DG14 and EF.DG15, so a tampered file can
make a mechanism impossible to run. That shows as a failed hash or signature,
not as a failed `chipAuthenticity`.

## Known limits of both engines

- **The issuer's country is not compared with the document's.** `trustChain`
  says the signer certificate was issued by one of the anchors you supplied,
  whichever country that anchor belongs to. If your anchors cover several
  countries, compare the country of the issuing certificate with the issuing
  state of the MRZ yourself when that matters to you.
- **Each check stands alone.** `chipAuthenticity` can be `PASSED` while
  `dataGroupHashes` or `sodSignature` is `FAILED`: the mechanism ran with the
  keys the chip presented, and it is the other two checks that say whether
  those keys are the issuer's. A genuine chip needs all of them.

## PACE-CAM failures

A PACE-CAM failure normally ends the read with an error. With gmrtd and
`bacFallback` set to continue after any PACE error, the read goes on and the
failed PACE-CAM makes `chipAuthenticity` `FAILED`.

The gmrtd engine tells a few verification errors apart by the text of gmrtd's
error messages, because gmrtd v1.10.0 has no typed errors for them. An
unknown text counts as a failed signature. This is checked again on every
gmrtd upgrade.

One more difference was observed and is not pinned by a test yet: when the
face image is in an ISO/IEC 39794-5 block that gmrtd cannot parse (or that
holds more than one representation), `gmrtd` fails the whole read with
`Unexpected`, while `jmrtd` returns the document, with the image when the core
finds it and without it otherwise.
