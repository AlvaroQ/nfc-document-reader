# Dates to watch when you use trust anchors

Trust anchors are certificates, and certificates end. The library does not
warn you before one does: a read simply reports `trustChain` as
`NOT_AVAILABLE` or `FAILED` from that day on, with a reason. Keep the dates below in your
own calendar.

## What ends, and what happens then

| What ends | What you see | What to do |
|---|---|---|
| The issuer certificate you ship with your application (the CSCA of the state that publishes the master list) | `TrustListLoader.load()` returns `Unavailable(NOT_VERIFIED)`, also for the list already kept on the device. Every read reports `trustChain` `NOT_AVAILABLE` (`NO_TRUST_ANCHORS`). | Ship the publisher's next CSCA certificate **before** that date, in an application update. `MasterListSource.issuerCertificates` takes several: give the old and the new one together during the change. |
| The certificate of the master list signer | The same, until the publisher issues a list under a new signer. A new signer under the same CSCA needs nothing from you. | Nothing, unless the new signer comes under a new CSCA: then as above. |
| A CSCA certificate inside the list | Documents signed under it can report `trustChain` `FAILED` with `CERTIFICATE_NOT_VALID` once it has ended, also genuine ones still in use. Not tried with a real document. | Nothing you can change. Decide beforehand what your application does with that result. |
| A CSCA that is not in the list you chose | Documents issued under it report `NOT_AVAILABLE` with `NO_MATCHING_TRUST_ANCHOR`: nothing was checked, the document is neither shown genuine nor forged. | Use a list that carries it, or supply that certificate yourself. |

The loader does not read certificate revocation lists: a certificate withdrawn
before its end date is still accepted.

## How to find the dates

`tools/trust-list-cli` writes every certificate of a list as a DER file. The
end date of each is one command away:

```bash
openssl x509 -inform DER -in <file>.cer -noout -subject -enddate
```

Run it on the issuer certificate you ship as well. Master list publishers
replace their own CSCA every few years, and state the fingerprint of the new
one on their site: obtain it there, not from the list.

## Dates recorded for Spain

Read from the lists published in 2026-11; check them again against a current
list before relying on them.

| Certificate | Ends |
|---|---|
| Spanish CSCA 2 | 2027-10-11 |
| Link certificate from Spanish CSCA 3 to CSCA 4 | 2027-05-18 |
| Spanish CSCA 3 | 2032-09-07 |
| Spanish CSCA 4 | 2037-08-18 |

Spain started a new root in 2025-11. A list that does not carry it gives
`NOT_AVAILABLE` with `NO_MATCHING_TRUST_ANCHOR` for passports issued under it.
