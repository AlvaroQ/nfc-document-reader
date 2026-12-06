// Package facade is the surface of gmrtd that the Kotlin engine binds to
// through gomobile. It differs from gmrtd's own mobile package in three
// ways: trust anchors come from the caller and nothing is trusted by
// default, each check is reported on its own, and no error text leaves Go
// (texts can carry document data).
package facade

import (
	"bytes"
	"errors"
	"log/slog"
	"maps"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/gmrtd/gmrtd/cms"
	"github.com/gmrtd/gmrtd/document"
	"github.com/gmrtd/gmrtd/iso7816"
	"github.com/gmrtd/gmrtd/oid"
	"github.com/gmrtd/gmrtd/password"
	"github.com/gmrtd/gmrtd/reader"
)

func init() {
	// gmrtd logs through the default logger; its lines can carry document data.
	slog.SetDefault(slog.New(slog.DiscardHandler))
}

// Transceiver sends one command APDU and returns the whole response APDU.
// A response shorter than two bytes means the document is gone.
type Transceiver interface {
	Transceive(apdu []byte) []byte
}

// Listener is told which phase of the read starts (gmrtd phase numbers);
// dataGroup is set while a data group is read.
type Listener interface {
	Phase(phase int, dataGroup int)
}

// Why a read failed.
const (
	FailureNone              = 0
	FailureOther             = 1
	FailureAccessControl     = 2
	FailureNoSecureMessaging = 3
	FailureConnectionLost    = 4
	FailureBadCredential     = 5
)

// The state of one check.
const (
	CheckNotAvailable = 0
	CheckPassed       = 1
	CheckFailed       = 2
)

// Why the trust chain is not "passed".
const (
	ChainReasonNone             = 0
	ChainReasonNoAnchors        = 1
	ChainReasonNoMatchingAnchor = 2
	// The issuer signature holds and a certificate is outside its dates now.
	ChainReasonNotValid = 3
)

// The mechanism the chip answer comes from: the one that proved the chip, the
// one that failed, or PACE-CAM when it ran and its key was not verified.
const (
	ChipMethodNone                 = 0
	ChipMethodChipAuthentication   = 1
	ChipMethodPaceCam              = 2
	ChipMethodActiveAuthentication = 3
)

// Why chip authenticity is "not available".
const (
	ChipReasonNone = 0
	// The document offers no Chip Authentication, PACE-CAM or Active Authentication.
	ChipReasonNotOffered = 1
	// The document may offer a mechanism, but it could not be checked.
	ChipReasonUnreadable = 2
	// A mechanism ran, and this engine does not verify the key it ran with.
	ChipReasonNotVerified = 3
)

// Files of a document, as asked from Result.File.
const (
	FileCardAccess = 0
	FileCom        = 30
	FileSod        = 29
	// Data groups use their number: 1, 2, 11, 12, 14, 15.
)

// Reader reads one document. Configure it, then call ReadMrz or ReadCan once.
type Reader struct {
	mu          sync.Mutex
	transceiver Transceiver
	listener    Listener
	anchors     cms.GenericCertPool
	maxLe       int
	wanted      map[int]bool
	skipPace    bool
	bacAfterAny bool
	aaChallenge []byte
}

func NewReader(transceiver Transceiver, listener Listener) *Reader {
	return &Reader{transceiver: transceiver, listener: listener}
}

// AddTrustAnchor adds one DER certificate of an issuing authority.
func (r *Reader) AddTrustAnchor(der []byte) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	// The binding lends der for this call only, and a parsed certificate
	// points into the bytes it was parsed from: keep a copy.
	if err := r.anchors.Add(bytes.Clone(der)); err != nil {
		return errors.New("not a certificate")
	}
	return nil
}

// SetMaxLe sets the largest answer asked for in one command; above 256 uses extended length.
func (r *Reader) SetMaxLe(maxLe int) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.maxLe = maxLe
}

// ReadDataGroup asks for one more data group: 1, 2, 11 or 12; another number
// is ignored. EF.DG14 and EF.DG15 are always read, they hold the keys of the
// chip. No other data group is asked from the chip.
func (r *Reader) ReadDataGroup(number int) {
	r.mu.Lock()
	defer r.mu.Unlock()
	switch number {
	case 1, 2, 11, 12:
		if r.wanted == nil {
			r.wanted = map[int]bool{}
		}
		r.wanted[number] = true
	}
}

// SkipPace goes straight to BAC.
func (r *Reader) SkipPace() {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.skipPace = true
}

// AllowBacAfterAnyPaceError tries BAC after PACE failed for any reason.
func (r *Reader) AllowBacAfterAnyPaceError() {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.bacAfterAny = true
}

// SetActiveAuthenticationChallenge sets the 8 bytes the chip signs.
func (r *Reader) SetActiveAuthenticationChallenge(challenge []byte) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.aaChallenge = bytes.Clone(challenge)
}

// ReadMrz reads with the key made of document number, date of birth and date of expiry.
func (r *Reader) ReadMrz(documentNumber, dateOfBirth, dateOfExpiry string) *Result {
	pass, err := password.NewPasswordMrzi(documentNumber, dateOfBirth, dateOfExpiry)
	if err != nil {
		return &Result{failure: FailureBadCredential}
	}
	return r.read(pass)
}

// ReadCan reads with the card access number.
func (r *Reader) ReadCan(can string) *Result {
	return r.read(password.NewPasswordCan(can))
}

type transceiverAdapter struct {
	transceiver Transceiver
	lost        bool
	lastSW      int
}

func (a *transceiverAdapter) Transceive(cla int, ins int, p1 int, p2 int, data []byte, le int, encodedData []byte) []byte {
	if a.lost {
		return nil
	}
	response := a.transceiver.Transceive(encodedData)
	if len(response) < 2 {
		a.lost = true
		return nil
	}
	a.lastSW = int(response[len(response)-2])<<8 | int(response[len(response)-1])
	return response
}

type statusAdapter struct {
	listener Listener
}

func (a *statusAdapter) Status(status reader.Status) {
	if a.listener != nil {
		a.listener.Phase(int(status.Phase), status.DataGroup)
	}
}

func (r *Reader) read(pass *password.Password) (result *Result) {
	r.mu.Lock()
	defer r.mu.Unlock()

	result = &Result{}
	adapter := &transceiverAdapter{transceiver: r.transceiver}

	defer func() {
		if recovered := recover(); recovered != nil {
			result = &Result{failure: FailureOther}
		}
		result.lastSW = adapter.lastSW
		if adapter.lost {
			result.failure = FailureConnectionLost
		}
	}()

	nfc := iso7816.NewNfcSession(adapter)
	if r.maxLe > 0 {
		nfc.SetMaxLe(r.maxLe)
	}

	// The pool is always non-nil; empty means nothing is trusted.
	gmrtdReader := reader.NewReader(&statusAdapter{listener: r.listener}, nfc, &r.anchors)
	asked := map[int]bool{14: true, 15: true}
	for dataGroup := range r.wanted {
		asked[dataGroup] = true
	}
	gmrtdReader.OnlyDataGroups(slices.Collect(maps.Keys(asked)))
	if r.skipPace {
		gmrtdReader.SkipPace()
	}
	if r.bacAfterAny {
		gmrtdReader.AllowBacFallbackOnPaceError()
	}
	if len(r.aaChallenge) == 8 {
		var err error
		if gmrtdReader, err = gmrtdReader.WithAAChallenge(r.aaChallenge); err != nil {
			result.failure = FailureOther
			return result
		}
	}

	docEx, _, err := gmrtdReader.ReadDocument(pass, nil, nil)
	if docEx != nil {
		result.fill(docEx, asked, &r.anchors)
	}
	if err != nil {
		result.notes = append(result.notes, "read: "+err.Error())
		result.failure = failureKind(docEx, err)
	}
	return result
}

func failureKind(docEx *document.DocumentEx, err error) int {
	if errors.Is(err, reader.ErrNoSecureMessaging) {
		return FailureNoSecureMessaging
	}
	if docEx != nil {
		session := &docEx.Session
		if (session.PaceErr != nil && errors.Is(err, session.PaceErr)) ||
			(session.BacErr != nil && errors.Is(err, session.BacErr)) {
			return FailureAccessControl
		}
	}
	return FailureOther
}

// Result is what one read produced. On failure the access fields still tell how far it got.
type Result struct {
	failure int
	lastSW  int

	paceAttempted bool
	paceSucceeded bool
	bacAttempted  bool
	bacSucceeded  bool

	files map[int][]byte

	hashes      int
	signature   int
	chain       int
	chainReason int

	// EF.SOD lists EF.DG14 or EF.DG15 and the chip did not give it.
	keysWithheld bool

	chip        int
	chipMethod  int
	chipReason  int
	aaSignature []byte

	// See chipdiag.go: stages, status words and identifiers only.
	chipDiagnostics string

	// Error texts, kept for the debug build only (debug.go).
	notes []string
}

func (r *Result) Failure() int { return r.failure }

// LastStatusWord is the status word of the last answer of the chip, 0 when there was none.
func (r *Result) LastStatusWord() int { return r.lastSW }

func (r *Result) PaceAttempted() bool { return r.paceAttempted }
func (r *Result) PaceSucceeded() bool { return r.paceSucceeded }
func (r *Result) BacAttempted() bool  { return r.bacAttempted }
func (r *Result) BacSucceeded() bool  { return r.bacSucceeded }

// File returns a file exactly as stored on the chip, or nil when it was not read.
func (r *Result) File(id int) []byte { return r.files[id] }

func (r *Result) DataGroupHashes() int        { return r.hashes }
func (r *Result) SodSignature() int           { return r.signature }
func (r *Result) TrustChain() int             { return r.chain }
func (r *Result) TrustChainReason() int       { return r.chainReason }
func (r *Result) ChipAuthenticity() int       { return r.chip }
func (r *Result) ChipReason() int             { return r.chipReason }
func (r *Result) ChipMethod() int             { return r.chipMethod }
func (r *Result) ActiveAuthSignature() []byte { return r.aaSignature }

// ChipDiagnostics tells, without key material or holder data, at which stage
// the chip-authenticity step failed and what EF.DG14 announces. Empty when
// the step did not fail.
func (r *Result) ChipDiagnostics() string { return r.chipDiagnostics }

// fill takes the read apart. asked holds the data groups the chip was asked for.
func (r *Result) fill(docEx *document.DocumentEx, asked map[int]bool, anchors *cms.GenericCertPool) {
	session := &docEx.Session
	r.paceAttempted = session.PaceResult != nil || session.PaceErr != nil
	r.paceSucceeded = session.PaceResult != nil && session.PaceResult.Success
	r.bacAttempted = session.BacResult != nil || session.BacErr != nil
	r.bacSucceeded = session.BacResult != nil && session.BacResult.Success

	r.fillDocument(&docEx.Document, asked, anchors)
	r.chipAuthenticity(session)
}

func (r *Result) fillDocument(doc *document.Document, asked map[int]bool, anchors *cms.GenericCertPool) {
	mf := &doc.Mf
	lds := &mf.Lds1
	r.files = map[int][]byte{}
	if mf.CardAccess != nil {
		r.files[FileCardAccess] = mf.CardAccess.RawData
	}
	if lds.Com != nil {
		r.files[FileCom] = lds.Com.RawData
	}
	if lds.Sod != nil {
		r.files[FileSod] = lds.Sod.RawData
	}
	if lds.Dg1 != nil {
		r.files[1] = lds.Dg1.RawData
	}
	if lds.Dg2 != nil {
		r.files[2] = lds.Dg2.RawData
	}
	if lds.Dg11 != nil {
		r.files[11] = lds.Dg11.RawData
	}
	if lds.Dg12 != nil {
		r.files[12] = lds.Dg12.RawData
	}
	if lds.Dg14 != nil {
		r.files[14] = lds.Dg14.RawData
	}
	if lds.Dg15 != nil {
		r.files[15] = lds.Dg15.RawData
	}

	var listed []int
	if lds.Sod != nil && lds.Sod.LdsSecurityObject != nil {
		for _, hash := range lds.Sod.LdsSecurityObject.DataGroupHashValues {
			listed = append(listed, hash.DataGroupNumber)
		}
	}
	missing := withheld(listed, asked, r.files)
	r.keysWithheld = slices.Contains(missing, 14) || slices.Contains(missing, 15)
	r.passiveAuthentication(doc, anchors, missing)
}

// withheld gives the data groups that EF.SOD lists, that the chip was asked
// for, and that it did not give. gmrtd reads "file not found" as a file the
// document does not have; the signed list says it has it.
func withheld(listed []int, asked map[int]bool, files map[int][]byte) []int {
	var missing []int
	for _, dataGroup := range listed {
		if asked[dataGroup] && len(files[dataGroup]) == 0 {
			missing = append(missing, dataGroup)
		}
	}
	return missing
}

// passiveAuthentication runs the three checks apart, so that one failing
// does not hide the others. gmrtd's own PassiveAuth stops at the first
// failure and needs an authority of the document's country to start.
func (r *Result) passiveAuthentication(doc *document.Document, anchors *cms.GenericCertPool, missing []int) {
	sod := doc.Mf.Lds1.Sod
	if sod == nil || sod.SD == nil {
		return
	}

	hashes, err := doc.DgHashes()
	switch {
	case err != nil:
		r.hashes = CheckFailed
	case len(hashes) == 0:
		// Nothing was compared, so nothing is proven.
		r.hashes = CheckNotAvailable
	default:
		r.hashes = CheckPassed
	}
	for id, hash := range hashes {
		if expected := sod.DgHash(id); len(expected) == 0 || !bytes.Equal(hash, expected) {
			r.hashes = CheckFailed
		}
	}
	// What was read matches, and the chip kept back a file of the signed list:
	// the document is not the one that was signed.
	if len(missing) > 0 {
		r.hashes = CheckFailed
	}

	// Without anchors the verification can only stop at the chain: that it
	// gets there proves the signature of the document signer.
	_, err = sod.SD.Verify(&cms.GenericCertPool{})
	switch {
	case err == nil || strings.Contains(err.Error(), chainErrorMark):
		r.signature = CheckPassed
	case strings.Contains(err.Error(), signerCertificateErrorMark):
		// gmrtd refuses the signer certificate (extensions, validity period)
		// before it looks at the signature: the signature stays unchecked,
		// and the certificate is a failure of the chain, with or without anchors.
		// A plain one: nothing vouches for this certificate yet.
		r.notes = append(r.notes, "signer certificate: "+err.Error())
		r.chain, r.chainReason = CheckFailed, ChainReasonNone
		return
	default:
		r.signature = CheckFailed
		r.notes = append(r.notes, "signature: "+err.Error())
	}

	if anchors.Count() == 0 {
		r.chain, r.chainReason = CheckNotAvailable, ChainReasonNoAnchors
		return
	}
	if r.signature != CheckPassed {
		r.chain, r.chainReason = CheckFailed, ChainReasonNone
		return
	}
	var note string
	if r.chain, r.chainReason, note = chainCheck(sod.SD, anchors, time.Now()); note != "" {
		r.notes = append(r.notes, "chain: "+note)
	}
}

// chainCheck verifies the signer certificates against the anchors, then their
// dates at now. gmrtd judges the dates at the signing time the document
// states; the dates at now come last, so that not valid is only ever said of
// certificates whose issuer signature holds: a forger's certificate, with any
// dates, stays a plain failure or an unknown issuer.
func chainCheck(signed *cms.SignedData, anchors *cms.GenericCertPool, now time.Time) (status, reason int, note string) {
	chain, err := signed.Verify(anchors)
	if err != nil {
		status, reason = chainVerdict(err, issuerGiven(signed, anchors))
		return status, reason, err.Error()
	}
	signers, err := signed.SignerCertificates()
	if err != nil || len(signers) == 0 || len(chain) == 0 {
		return CheckFailed, ChainReasonNone, "verified without certificates"
	}
	for i := range signers {
		if !insideItsDates(&signers[i], now) {
			return CheckFailed, ChainReasonNotValid, ""
		}
	}
	for _, der := range chain {
		certs, err := cms.ParseCertificates(der)
		if err != nil {
			return CheckFailed, ChainReasonNone, "chain certificate unreadable"
		}
		for i := range certs {
			if !insideItsDates(&certs[i], now) {
				return CheckFailed, ChainReasonNotValid, ""
			}
		}
	}
	return CheckPassed, ChainReasonNone, ""
}

func insideItsDates(cert *cms.Certificate, now time.Time) bool {
	notBefore, notAfter, err := cert.TbsCertificate.Validity.Parse()
	return err == nil && !now.Before(notBefore) && !now.After(notAfter)
}

// chainVerdict tells an issuer the anchors say nothing about (not available:
// nothing was checked) from a chain that was checked and did not hold
// (failed). Reason none with a failure reads as a mismatch on the Kotlin side.
// A refusal over dates stays a failure even with an unknown issuer, and a
// plain one: here the issuer signature was not shown to hold (chainCheck).
func chainVerdict(err error, issuerGiven bool) (status, reason int) {
	switch {
	case err == nil:
		return CheckPassed, ChainReasonNone
	case strings.Contains(err.Error(), "validity") || strings.Contains(err.Error(), "expired"):
		return CheckFailed, ChainReasonNone
	case !issuerGiven:
		return CheckNotAvailable, ChainReasonNoMatchingAnchor
	default:
		return CheckFailed, ChainReasonNone
	}
}

// issuerGiven reports whether an anchor carries the issuer name of every
// signer certificate. gmrtd finds the issuer by key identifier, which a forged
// certificate chooses freely: by name, a certificate that claims a given
// authority and is not signed by it stays a failure. When the names cannot be
// read the answer is true, so that the refusal stays a failure.
func issuerGiven(signed *cms.SignedData, anchors *cms.GenericCertPool) bool {
	signers, err := signed.SignerCertificates()
	if err != nil || len(signers) == 0 {
		return true
	}
	given := anchors.All()
	for i := range signers {
		name, err := signers[i].TbsCertificate.IssuerRDN()
		if err != nil {
			return true
		}
		found := false
		for j := range given {
			if subject, err := given[j].TbsCertificate.SubjectRDN(); err == nil && subject.Equal(*name) {
				found = true
				break
			}
		}
		if !found {
			return false
		}
	}
	return true
}

// gmrtd v1.10.0 has no typed errors for these steps (cms/cms.go,
// SignerInfo verification), so they are told apart by their text. Check both
// marks again when the pinned version changes: an unknown text counts as a
// failed signature.
const (
	chainErrorMark             = "cert.Verify error"
	signerCertificateErrorMark = "[Verify] DS cert "
)

// Errors of gmrtd for a mechanism the library could not run: the key or the
// parameters were unusable, so the chip gave no wrong answer. gmrtd v1.10.0
// has no typed errors for them, so they are told apart by their text. Check
// the marks again when the pinned version changes: an unknown text counts as
// a failed chip.
var couldNotRunMarks = []string{
	"selectChipAuthParams error",
	"DH not currently supported",
	"[executeCA] unsupported public key type",
	"Asn1decodeSubjectPublicKeyInfo error",
	"unsupported SubjectPublicKeyInfo",
	"RsaPubKey error",
	"EcCurveAndPubKey error",
}

func couldNotRun(err error) bool {
	if err == nil {
		return false
	}
	for _, mark := range couldNotRunMarks {
		if strings.Contains(err.Error(), mark) {
			return true
		}
	}
	return false
}

// chipVerdict joins the mechanisms into one answer. A mechanism that ran and
// failed is never hidden by another one that passed. A mechanism the library
// could not run is not a failure: another one that passed decides, and with
// none the chip was not checked. With nothing run, the reason tells a document
// that offers no mechanism from one that could not be checked.
//
// A PACE-CAM that passed never decides. Its public key comes from
// EF.CardSecurity, which the data group hashes do not cover and whose
// signature is not verified here, so a clone passes it with a key pair of its
// own. Chip Authentication and Active Authentication take their keys from
// EF.DG14 and EF.DG15, which the hashes do cover: one of them that passed
// decides, and with none the chip was not checked.
func chipVerdict(ca, cam, aa bool, caErr, camErr, aaErr error, dg14 []byte, keysWithheld bool) (chip, method, reason int) {
	failed := func(err error) bool { return err != nil && !couldNotRun(err) }
	switch {
	case failed(caErr):
		return CheckFailed, ChipMethodChipAuthentication, ChipReasonNone
	case failed(camErr):
		return CheckFailed, ChipMethodPaceCam, ChipReasonNone
	case failed(aaErr):
		return CheckFailed, ChipMethodActiveAuthentication, ChipReasonNone
	case ca:
		return CheckPassed, ChipMethodChipAuthentication, ChipReasonNone
	case aa:
		return CheckPassed, ChipMethodActiveAuthentication, ChipReasonNone
	case cam:
		return CheckNotAvailable, ChipMethodPaceCam, ChipReasonNotVerified
	case couldNotRun(caErr) || couldNotRun(aaErr) || securityInfos(dg14) == "unparsed" || keysWithheld:
		// keysWithheld: the signed list names a key file the chip would not
		// give, so the document does offer a mechanism and it was not checked.
		return CheckNotAvailable, ChipMethodNone, ChipReasonUnreadable
	}
	return CheckNotAvailable, ChipMethodNone, ChipReasonNotOffered
}

// paceCamErr is the PACE error when a PACE-CAM configuration had been
// selected. It is only reachable when the read went on with BAC after a PACE
// error. PaceResult.Oid is set once a configuration is selected, so a PACE
// that was never started is not a failed chip.
func paceCamErr(session *document.Session) error {
	if session.PaceErr == nil || session.PaceResult == nil {
		return nil
	}
	o := session.PaceResult.Oid
	if o.Equal(oid.OidPaceEcdhCamAesCbcCmac128) || o.Equal(oid.OidPaceEcdhCamAesCbcCmac192) || o.Equal(oid.OidPaceEcdhCamAesCbcCmac256) {
		return session.PaceErr
	}
	return nil
}

func (r *Result) chipAuthenticity(session *document.Session) {
	ca := session.ChipAuthResult != nil && session.ChipAuthResult.Success
	cam := session.PaceCamResult != nil && session.PaceCamResult.Success
	aa := session.ActiveAuthResult != nil && session.ActiveAuthResult.Success
	if session.ActiveAuthResult != nil && session.ActiveAuthResult.Evidence != nil {
		r.aaSignature = session.ActiveAuthResult.Evidence.Signature
	}
	for name, e := range map[string]error{"ca": session.ChipAuthErr, "aa": session.ActiveAuthErr, "pace": session.PaceErr, "bac": session.BacErr} {
		if e != nil {
			r.notes = append(r.notes, name+": "+e.Error())
		}
	}
	r.chip, r.chipMethod, r.chipReason = chipVerdict(ca, cam, aa, session.ChipAuthErr, paceCamErr(session), session.ActiveAuthErr, r.files[14], r.keysWithheld)
	if r.chip == CheckFailed {
		r.chipDiagnostics = "ca: " + failureShape(session.ChipAuthErr) + " | aa: " + failureShape(session.ActiveAuthErr) +
			" | dg14: " + securityInfos(r.files[14])
	}
}
