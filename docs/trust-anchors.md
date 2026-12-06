# Trust anchors

The `trustChain` check needs certificates you trust: the trust anchors. The
library ships no certificate data. You choose which certificates to trust and
pass them as DER certificates, or you let the optional trust-list artifact
load them from a master list on the device.

A master list is a signed collection of the certificates of issuing
authorities. A master list proves nothing by itself: anybody can sign one, so
both tools below accept a list only when its signer was issued by a
certificate you give them.

## The command-line tool

The helper tool in `tools/trust-list-cli` verifies a master list and writes its
certificates as DER files:

```bash
./gradlew :nfc-document-reader-trust-list-cli:run --args="--input <list.ml | https URL> --issuer <authority certificate> --output <new folder>"
```

It accepts a list only when its signature verifies and its signer was issued by
the certificate you give with `--issuer`. You must obtain that certificate
through another channel and compare it with the fingerprint its owner
publishes. `--help` lists the remaining options.

The tool does not judge the listed certificates: expired ones are written too,
and it does not read certificate revocation lists. Its tests use generated
lists.

## Trust anchors from a master list on the device

A list changes every few weeks. Instead of shipping its certificates with your
application, the optional `nfc-document-reader-trust-list` artifact downloads
the list on the device, verifies it and keeps it until it is due for refresh.
You ship one thing: the certificate of the authority that signs the list,
obtained through another channel and compared with the fingerprint its owner
publishes. The library ships none and names no list: which list you use, and
whether its terms allow your use, is your decision.

```kotlin
val source = MasterListSource(
    name = "publisher",                       // your name for the files kept on the device
    url = "https://…/master-list.zip",        // the list (.ml), or a zip that holds exactly one
    issuerCertificates = listOf(issuerCertificate),   // DER, shipped with your application
)
val loader = TrustListLoader(source, verifier, cacheDirectory = context.noBackupFilesDir.path + "/trust-list")

val list = loader.load()                      // suspends; downloads only when nothing fresh is kept
val options = ReadOptions { trustAnchors = list.trustAnchorsOrNone() }
```

`verifier` is `BouncyCastleMasterListVerifier()` (Android, in this artifact) or
`GmrtdMasterListVerifier()` (Android and iOS, in the gmrtd engine, on the code
that engine already carries). On iOS, give a folder of your application, such
as one under Application Support.

- A list is used only when its signature verifies, its signer is a master list
  signer inside its validity period, and that signer was issued by a
  certificate you gave. The rules are those of the command-line tool above.
  `GmrtdMasterListVerifier` asks two more things of the signer certificate: the
  digitalSignature key usage and an authority key identifier that matches its
  issuer.
- Anything else gives no anchors: a failed download, an answer that is not the
  list, a list that does not verify. `trustAnchorsOrNone()` is then
  `TrustAnchors.None` and the `trustChain` check of a read is `NOT_AVAILABLE`,
  never `PASSED`. `TrustListResult.Unavailable.reason` says which of the three
  it was.
- The kept list is verified again on every `load()`: a file changed on the
  device never becomes a trust anchor, and a list stops being used when its
  signer or your issuer certificate expires. Replace the issuer certificate in
  your application before that date.
- When a refresh fails, an older kept list that still verifies is returned,
  with the failure in `refreshFailure`; `fetchedAtEpochSeconds` tells you how
  old it is, and whether that is acceptable is your decision.
- The request is a plain https GET of the address you gave. It carries no data
  about any document or person, and nothing about a read is stored. An answer
  over 16 MiB is refused.
- The listed certificates are not judged, as with the tool: expired ones are
  handed on, and certificate revocation lists are not read.
- An older list is not told from a newer one. Whoever can write into your cache
  folder, or answer for the address of the list, can put back an earlier
  genuine list for as long as its signer is inside its validity period:
  certificates added since are then missing (their documents report
  `NO_MATCHING_TRUST_ANCHOR`), and ones removed since are back. Keep the folder
  private to your application.
- To use several lists, make one loader for each source and give the read the
  certificates of all of them together. A document whose issuer is in none of
  them reports `trustChain` `NOT_AVAILABLE`, not `FAILED`.
- On iOS the size of an answer is known only once it has arrived: an address
  that answers with far more than 16 MiB costs memory before it is refused.
- Certificates end: see [the dates to watch](trust-anchor-expiry.md).

The [tested documents](tested-documents.md) table records one read with anchors
loaded this way on an Android phone and on an iPhone, made with earlier builds
of the binaries.
