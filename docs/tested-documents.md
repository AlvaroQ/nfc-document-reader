# Tested documents

A document type is declared supported only after a real one has been read.
Each row records country, type, year of issue, protocols, phone, engine and
result. Nothing personal is recorded.

| Country | Type | Year | Access | Chip authenticity | Phone | Engine | Result |
|---|---|---|---|---|---|---|---|
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key | Chip Authentication: passed since the fix of the note (FAILED before it) | OnePlus Nord N10, Android 11 | gmrtd | Read. Hashes and signature passed, no trust anchors supplied, JPEG 2000 photo (ISO 19794-5, 17 kB) decoded, 5.4 s |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key | Chip Authentication: passed | OnePlus Nord N10, Android 11 | JMRTD | Read. Hashes and signature passed, no trust anchors supplied, photo decoded, 6.1 s |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key | Chip Authentication: passed since the fix of the note (FAILED before it) | iPhone XS, iOS 18.7 | gmrtd | Read twice, once per polling option (ISO 14443 and PACE). Hashes and signature passed, no trust anchors supplied, photo decoded, 10.7 s and 13.6 s; once more after the fix, 5.2 s |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key | Chip Authentication: passed | OPPO CPH2797, Android 17 | gmrtd | Read. Hashes and signature passed, no trust anchors supplied, JPEG 2000 photo (ISO 19794-5, 17 kB) decoded, 5.7 s |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key | Chip Authentication: passed | OPPO CPH2797, Android 17 | JMRTD | Read. Hashes and signature passed, no trust anchors supplied, photo decoded, 4.5 s |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key | Chip Authentication: passed | OnePlus Nord N10, Android 11 | JMRTD | Read from an app with trust anchors loaded from a master list on the device. Hashes and signature passed; trust chain: signature by the country authority holds, signer certificate past its dates (`CERTIFICATE_NOT_VALID`), the document itself is expired |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key | Chip Authentication: passed | iPhone XS, iOS 18.7 | gmrtd | Read from the same app with the same trust anchors. Hashes and signature passed; trust chain: same answer as JMRTD (`CERTIFICATE_NOT_VALID`) |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key from the camera scan | Chip Authentication: passed | OnePlus Nord N10, Android 11 | gmrtd | Read with the app of `app/` and the current binaries. Hashes and signature passed, no trust anchors supplied, JPEG 2000 photo (ISO 19794-5, 17 kB) decoded, 5.9 s |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key from the camera scan | Chip Authentication: passed, proven by a command under the new keys | OnePlus Nord N10, Android 11 | JMRTD | Read with the app of `app/` and the current binaries. Hashes and signature passed, no trust anchors supplied, JPEG 2000 photo (ISO 19794-5, 17 kB) decoded, 5.6 s |
| ESP | Passport (P, TD3) | 2015 | PACE, MRZ key | Chip Authentication: passed | iPhone XS, iOS 18.7 | gmrtd | Read with the app of `app/` and the current binaries, once per polling option, with the camera scan filling the key. ISO 14443: hashes and signature passed, no trust anchors supplied, JPEG 2000 photo (ISO 19794-5, 17 kB) decoded, 4.4 s. PACE: same results, 4.1 s |

All rows are the same passport, read on 2026-11-25 and 2026-11-26, and the
last three on 2026-12-06 with the current binaries (with the camera scan filling
the key on both platforms). It is an
expired passport: its signer certificate was valid from 2015 to 2025 and was
issued by the second Spanish country authority certificate, valid to 2027.

Note, defect fixed on 2026-11-26: on iOS the gmrtd engine found no issuer for
any document ("no matching trust anchor"), because the facade kept anchors in
memory the binding lends for one call only. The facade now copies them.

Note, defect fixed on 2026-11-25: the passport announces Chip Authentication
with 3DES and refuses the MSE:Set AT command (status word 6A88); it wants
MSE:Set KAT. The gmrtd engine reported the genuine chip as FAILED, while the
JMRTD engine passed. The gmrtd copy of this library now falls back to
MSE:Set KAT (`engine-gmrtd/go/third_party/PATCHES.md`), and the read
passes on both phones.

Not covered by any real read: a trust chain that passes with a certificate
inside its dates, Active Authentication, a CAN, a wrong key, a second country,
TD1 and TD2 documents.

After a read, the app shows one line with the engine, document
code, issuing state, access protocol, the four checks, the photo format and
the time. That line carries no holder data and is the source of a row here.

## Proven on the simulated chip only

Synthetic documents, signed by a throwaway authority created at run time:

- TD3 document opened with BAC, and with PACE (generic mapping, ECDH,
  AES-128) on `secp256r1` and `brainpoolP256r1`, with an MRZ key and with a CAN.
- Active Authentication (RSA) and Chip Authentication (ECDH, AES-128).
- Wrong MRZ key and wrong CAN, with the status words `6300` and `6982`.
- A changed data group, a wrong signature, a foreign trust anchor, an expired
  signer certificate, a chip that fails Active Authentication.
- A chip that refuses extended length, and a document removed halfway.

Not covered by any test: PACE with integrated or chip-authentication mapping,
Diffie-Hellman or 3DES variants, ECDSA Active Authentication against a chip,
TD1 and TD2 chips, DG11 and DG12 content.

## Face image containers and photo decoding

- ISO/IEC 39794-5 (tag 7F2E): read from the simulated chip by both engines,
  with a block that carries the mandatory fields only. No real document with
  this container has been read.
- `nfc-document-reader-photo`: JPEG, JPEG 2000 files and bare JPEG 2000
  codestreams are decoded on an emulator from pictures generated in the test
  (one plain colour). No face image of a real document has been decoded with it.
- There is no photo decoding for iOS yet.
