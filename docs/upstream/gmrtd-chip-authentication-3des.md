# Draft notice for the gmrtd project (NOT SENT)

Status: draft. Sending it is the owner's decision. It holds no document or
holder data: the DG14 summary below lists object identifiers, small integers
and the first four bytes of a public curve prime.

---

**Title:** Chip Authentication fails on a passport that announces
`id-CA-ECDH-3DES-CBC-CBC` and refuses MSE:Set AT (6A88)

**Version:** gmrtd v1.10.0 (commit `553022450c8c9821293afd51777476ba99455d61`),
through a gomobile binding on Android and iOS.

## What happens

A genuine Spanish passport (P, TD3, PACE with the MRZ key) is read
correctly, but Chip Authentication fails:

```
[DoChipAuth] [executeCA] [doCaEcdh] 'MSE:Set AT failed' sw=6A88
```

Another reader (JMRTD 0.8.10) completes Chip Authentication on the same
chip in the same conditions.

## What the chip announces in EF.DG14

- one `ChipAuthenticationPublicKeyInfo`: ECDH key (`1.2.840.10045.2.1`) with
  explicit domain parameters (brainpoolP256r1 prime, `A9FB57DB..`), no key
  identifier;
- one `ChipAuthenticationInfo`: `0.4.0.127.0.7.2.2.3.2.1`
  (`id-CA-ECDH-3DES-CBC-CBC`), version 1, no key identifier;
- one `TerminalAuthenticationInfo` (`0.4.0.127.0.7.2.2.2`), version 1;
- four `PACEInfo` entries (`...2.2.4.2.1`, `...2.2.4.2.2`, `...2.2.4.1.1`,
  `...2.2.4.1.2`), version 2, parameter 13.

## Cause as we understand it

`chipauth/chip_auth.go`, `doCaEcdh`: gmrtd uses MSE:Set KAT only when it
infers the algorithm (no `ChipAuthenticationInfo`). When the chip announces
3DES explicitly, gmrtd sends MSE:Set AT + GENERAL AUTHENTICATE. ICAO 9303
part 11 describes an MSE:Set KAT variant of Chip Authentication for 3DES
secure messaging, and this chip refuses MSE:Set AT with 6A88.

(TO CHECK BEFORE SENDING: quote the exact section of Doc 9303 part 11; it
was written from memory and not looked up.)

Your test `TestChipAuthMY` holds the trace of a passport that announces 3DES
and accepts MSE:Set AT, so "always MSE:Set KAT for 3DES" breaks it. Both
kinds of chip exist.

## What we changed locally

MSE:Set AT stays first. When the chip announces 3DES and answers MSE:Set AT
with a failure status word, Chip Authentication starts again with
MSE:Set KAT; a transport error does not trigger it. To tell the two apart,
`MseSetAT` (`iso7816/nfc_session.go`) wraps a new `ErrMseRefused` when the
chip answers with a status word.

Result: the same passport passes Chip Authentication on two Android phones
and one iPhone; the upstream tests of `chipauth`, `iso7816` and `reader`
still pass. We did not add a Go test of the fallback itself (our own
simulated chip covers it outside your repository).

We can send the diff (two files) as a pull request if that helps.

## Not known

- Whether trying MSE:Set KAT first for 3DES would be safe on the passport of
  `TestChipAuthMY`.
- Any other country: one document was tested.
