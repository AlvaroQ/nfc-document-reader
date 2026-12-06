# Patched third-party code

## gmrtd

`gmrtd/` is a copy of `github.com/gmrtd/gmrtd` v1.10.0 (MIT, see
`gmrtd/LICENSE`), taken from the Go module cache and linked through the
`replace` line of `../go.mod`. The changes:

- `chipauth/chip_auth.go`, `doCaEcdh`: when a chip announces Chip
  Authentication with 3DES (`id-CA-ECDH-3DES-CBC-CBC`) and refuses MSE:Set AT
  with a status word, Chip Authentication starts again with MSE:Set KAT.
  Upstream used MSE:Set KAT only when it inferred the algorithm. A real
  Spanish passport that announces 3DES refuses MSE:Set AT with 6A88, so the
  genuine chip was reported as failed. MSE:Set AT stays first because
  upstream holds the trace of a passport that announces 3DES and accepts it
  (`TestChipAuthMY`). The simulated chip reproduces the refusal
  (`chipAuthenticationTripleDes`).
- `iso7816/nfc_session.go`: `MseSetAT` wraps the new `ErrMseRefused` when
  the chip answers with a status word of failure, so the case above can be
  told from a transport error.
- `reader/reader.go`, `chipAuthStillNeeded` (new, with its test
  `reader/chip_auth_after_pace_cam_test.go`): Chip Authentication runs even
  when PACE-CAM passed. Upstream skipped it after a passed PACE-CAM. The
  facade does not verify EF.CardSecurity, where the PACE-CAM key comes from,
  so PACE-CAM alone proves nothing about the chip here; Chip Authentication
  takes its key from EF.DG14, which the data group hashes cover. A passed
  Active Authentication still skips it, as upstream.
- `reader/reader.go`, `OnlyDataGroups` (new, with its test
  `reader/only_data_groups_test.go`): the read can be limited to a list of
  data groups. Upstream reads every data group EF.SOD lists (all but the
  images with `SkipImages`), so personal data nobody asked for crossed the
  radio and was parsed. The facade always passes the list: the data groups
  the caller asked for, plus EF.DG14 and EF.DG15. Without the call the
  behaviour is the upstream one.
- `pace/domain_param.go`, `cms/cms.go`, `cms/curves.go` and the tests
  `pace/pace_test.go`, `cms/curves_test.go`,
  `cms/verify_signature_fallback_test.go`,
  `cryptoutils/crypto_utils_test.go`: the import
  `github.com/osanderson/brainpool` becomes `github.com/alvaroq/nfc-document-reader/engine-gmrtd/go/third_party/brainpool`,
  and `go.mod` / `go.sum` drop the old module. That module publishes no
  licence, so nothing built with it could be redistributed. No other line
  changes: the own package offers the same seven functions (`P160r1` to
  `P512r1`). The tests of the copy that use these curves (`TestDoEcDh`,
  the Wycheproof ECDSA vectors of `cms`, `TestStandardisedDomainParams`,
  `TestDoPace_*`, `TestChipAuth*`) pass unchanged: `go test ./...` in
  `gmrtd/`.

- The copy is cut down to the packages the facade builds with (`activeauth`,
  `bac`, `chipauth`, `cms`, `cryptoutils`, `document`, `iso3166`, `iso7816`,
  `mrz`, `oid`, `pace`, `passiveauth`, `password`, `reader`, `tlv`, `utils`)
  and their tests, plus `internal/testlog`, which those tests use, `LICENSE`
  and `README.md`. Deleted:
  - the command line programs (`cmd/`), the HTML report (`htmlreport/`), the
    mobile layer (`mobile/`, replaced by `../facade`), the verifier
    (`verifier/`, with its sample document dump) and `internal/version`;
  - upstream's project files: `.github/`, `.gitignore`, `Makefile`,
    `AGENTS.md`, `CHANGELOG.md`, `CONTRIBUTING.md`, `SECURITY.md`, and
    `gmrtd_test.go`, which checked upstream's fuzzing workflow;
  - `cms/master_list/` and `cms/csca.go`, which embedded it: this
    repository holds no certificate file. The library never called
    `DefaultMasterList()`;
  - the two ASN.1 modules of `document/iso39794`, which no code reads;
  - the 42 tests that needed a deleted file: `cms/csca_test.go` (9), 29 tests
    of `cms`, `document` and `passiveauth` that verified upstream's sample
    documents against the embedded certificates, `FuzzSignedDataVerify`,
    `FuzzCertificateVerify`,
    `TestVerifyAlgorithmProtectionDeMasterList` and, in `reader`,
    `TestRequireAuthenticDocumentRealVerification`. The other 778 tests
    pass: `go test ./...` in `gmrtd/`. Signature and chain verification
    stays covered by the tests of `../facade`, with certificates generated
    in each run.
  - `go.mod` / `go.sum`: the requirements only the deleted packages had
    (`dumacp/smartcard`, `pkg/browser`, `golang.org/x/mobile` and its tool
    line). `../go.mod` now requires `golang.org/x/mobile` itself
    (`../tools.go`), at the same version, because `gomobile bind` needs it.
  The sample images of `document/*/test_data` stay: the tests of the kept
  packages read them.

To see the changes: `diff -ru $(go env GOMODCACHE)/github.com/gmrtd/gmrtd@v1.10.0 gmrtd`
(the deleted files show as "Only in").

The 3DES change is not reported upstream yet. The copy stays while either
change is needed: the Brainpool one lasts until upstream stops depending on
the unlicensed module.

## brainpool

`brainpool/` is not third-party code: it is this project's own package for
the curves of RFC 5639, under the licence of this project, written without
reading `osanderson/brainpool` or `ebfe/brainpool`. `parameters.go` and
`vectors_test.go` are generated from the text of RFC 5639, RFC 7027 and
RFC 6932 by `generate.py` (arguments: the folder holding `rfc5639.txt`,
`rfc7027.txt` and `rfc6932.txt`, and the output folder); RFC 7027 and RFC 6932 publish vectors for 224, 256, 384 and 512
bits only, so the 160, 192 and 320-bit curves are checked against a
separate affine implementation and against the tests of the gmrtd copy.
The arithmetic is not constant time. Test: `go test .` in `brainpool/`.
