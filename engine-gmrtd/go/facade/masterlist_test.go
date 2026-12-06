package facade

import (
	"archive/zip"
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/asn1"
	"fmt"
	"math/big"
	"testing"
	"time"
)

// Throwaway authorities and master lists, generated for each test run.

var testNow = time.Date(2026, 6, 1, 12, 0, 0, 0, time.UTC)
var testSerial int64

type testAuthority struct {
	priv *ecdsa.PrivateKey
	cert *x509.Certificate
}

type certOptions struct {
	authority bool
	listUsage bool
	// otherUsage gives an extended key usage that is not the master list one.
	otherUsage bool
	notAfter   time.Time
	// subjectKeyID replaces the identifier made for each certificate.
	subjectKeyID []byte
}

func testKeyPair(t *testing.T) *ecdsa.PrivateKey {
	t.Helper()
	priv, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	return priv
}

// testCertificate issues a certificate for priv under issuer (self-signed when issuer is nil).
func testCertificate(t *testing.T, name string, priv *ecdsa.PrivateKey, issuer *testAuthority, options certOptions) *x509.Certificate {
	t.Helper()
	testSerial++
	notAfter := options.notAfter
	if notAfter.IsZero() {
		notAfter = testNow.AddDate(1, 0, 0)
	}
	template := &x509.Certificate{
		SerialNumber: big.NewInt(testSerial),
		Subject:      pkix.Name{Country: []string{"UT"}, CommonName: name},
		NotBefore:    testNow.AddDate(0, 0, -30),
		NotAfter:     notAfter,
		KeyUsage:     x509.KeyUsageDigitalSignature,
		SubjectKeyId: []byte{byte(testSerial >> 8), byte(testSerial), 0x5c},
	}
	if options.subjectKeyID != nil {
		template.SubjectKeyId = options.subjectKeyID
	}
	if options.authority {
		template.IsCA = true
		template.BasicConstraintsValid = true
		// digitalSignature too, so that an authority is not refused for lacking it.
		template.KeyUsage = x509.KeyUsageCertSign | x509.KeyUsageCRLSign | x509.KeyUsageDigitalSignature
	}
	if options.listUsage {
		template.UnknownExtKeyUsage = []asn1.ObjectIdentifier{{2, 23, 136, 1, 1, 3}}
	}
	if options.otherUsage {
		template.ExtKeyUsage = []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}
	}
	parent, parentPriv := template, priv
	if issuer != nil {
		parent, parentPriv = issuer.cert, issuer.priv
	}
	der, err := x509.CreateCertificate(rand.Reader, template, parent, &priv.PublicKey, parentPriv)
	if err != nil {
		t.Fatal(err)
	}
	cert, err := x509.ParseCertificate(der)
	if err != nil {
		t.Fatal(err)
	}
	return cert
}

func newAuthority(t *testing.T, name string) *testAuthority {
	priv := testKeyPair(t)
	return &testAuthority{priv, testCertificate(t, name, priv, nil, certOptions{authority: true})}
}

func newSigner(t *testing.T, issuer *testAuthority, options certOptions) *testAuthority {
	priv := testKeyPair(t)
	return &testAuthority{priv, testCertificate(t, "Master List Signer", priv, issuer, options)}
}

func tlv(tag byte, parts ...[]byte) []byte {
	body := bytes.Join(parts, nil)
	out := []byte{tag}
	switch n := len(body); {
	case n < 0x80:
		out = append(out, byte(n))
	case n < 0x100:
		out = append(out, 0x81, byte(n))
	case n < 0x10000:
		out = append(out, 0x82, byte(n>>8), byte(n))
	default:
		out = append(out, 0x83, byte(n>>16), byte(n>>8), byte(n))
	}
	return append(out, body...)
}

func oidBytes(t *testing.T, oid ...int) []byte {
	t.Helper()
	out, err := asn1.Marshal(asn1.ObjectIdentifier(oid))
	if err != nil {
		t.Fatal(err)
	}
	return out
}

var masterListType = []int{2, 23, 136, 1, 1, 2}

// testMasterList builds the CMS signed object of a master list holding certs.
func testMasterList(t *testing.T, signer *testAuthority, certs []*x509.Certificate, contentType []int, version byte) []byte {
	t.Helper()
	return testMasterListSignedBy(t, []*testAuthority{signer}, certs, contentType, version)
}

// testMasterListSignedBy carries one signature and one certificate for each signer.
func testMasterListSignedBy(t *testing.T, signers []*testAuthority, certs []*x509.Certificate, contentType []int, version byte) []byte {
	t.Helper()
	var listed [][]byte
	for _, cert := range certs {
		listed = append(listed, cert.Raw)
	}
	content := tlv(0x30, tlv(0x02, []byte{version}), tlv(0x31, listed...))
	digest := sha256.Sum256(content)
	sha256Alg := tlv(0x30, oidBytes(t, 2, 16, 840, 1, 101, 3, 4, 2, 1))
	// In DER order: contentType, then messageDigest.
	attributes := [][]byte{
		tlv(0x30, oidBytes(t, 1, 2, 840, 113549, 1, 9, 3), tlv(0x31, oidBytes(t, contentType...))),
		tlv(0x30, oidBytes(t, 1, 2, 840, 113549, 1, 9, 4), tlv(0x31, tlv(0x04, digest[:]))),
	}
	toSign := sha256.Sum256(tlv(0x31, attributes...))
	var signerInfos, signerCerts [][]byte
	for _, signer := range signers {
		signature, err := ecdsa.SignASN1(rand.Reader, signer.priv, toSign[:])
		if err != nil {
			t.Fatal(err)
		}
		serial, err := asn1.Marshal(signer.cert.SerialNumber)
		if err != nil {
			t.Fatal(err)
		}
		signerInfos = append(signerInfos, tlv(0x30,
			tlv(0x02, []byte{1}),
			tlv(0x30, signer.cert.RawIssuer, serial),
			sha256Alg,
			tlv(0xa0, attributes...),
			tlv(0x30, oidBytes(t, 1, 2, 840, 10045, 4, 3, 2)),
			tlv(0x04, signature),
		))
		signerCerts = append(signerCerts, signer.cert.Raw)
	}
	signedData := tlv(0x30,
		tlv(0x02, []byte{3}),
		tlv(0x31, sha256Alg),
		tlv(0x30, oidBytes(t, contentType...), tlv(0xa0, tlv(0x04, content))),
		tlv(0xa0, signerCerts...),
		tlv(0x31, signerInfos...),
	)
	return tlv(0x30, oidBytes(t, 1, 2, 840, 113549, 1, 7, 2), tlv(0xa0, signedData))
}

type listFixture struct {
	publisher *testAuthority
	signer    *testAuthority
	listed    []*x509.Certificate
}

func newListFixture(t *testing.T) listFixture {
	publisher := newAuthority(t, "Publisher CSCA")
	return listFixture{
		publisher: publisher,
		signer:    newSigner(t, publisher, certOptions{listUsage: true}),
		listed:    []*x509.Certificate{newAuthority(t, "CSCA One").cert, newAuthority(t, "CSCA Two").cert, publisher.cert},
	}
}

func (f listFixture) list(t *testing.T) []byte {
	return testMasterList(t, f.signer, f.listed, masterListType, 0)
}

func refused(t *testing.T, what string, list, issuers []byte, at time.Time) {
	t.Helper()
	result, err := verifiedMasterList(list, issuers, at.Unix())
	if err == nil || result != nil {
		t.Errorf("%s: accepted, want refused", what)
	}
	if VerifyMasterList(list, issuers, at.Unix()) != nil {
		t.Errorf("%s: the exported function gave a list", what)
	}
}

func TestAListSignedUnderAGivenIssuerYieldsItsCertificates(t *testing.T) {
	f := newListFixture(t)
	other := newAuthority(t, "Another CSCA")

	// Several issuers are given as one concatenation.
	result, err := verifiedMasterList(f.list(t), append(bytes.Clone(other.cert.Raw), f.publisher.cert.Raw...), testNow.Unix())

	if err != nil {
		t.Fatalf("refused: %v", err)
	}
	if result.Count() != len(f.listed) {
		t.Fatalf("count = %d, want %d", result.Count(), len(f.listed))
	}
	for i, cert := range f.listed {
		if !bytes.Equal(result.Certificate(i), cert.Raw) {
			t.Errorf("certificate %d differs", i)
		}
	}
	if exported := VerifyMasterList(f.list(t), f.publisher.cert.Raw, testNow.Unix()); exported == nil || exported.Count() != len(f.listed) {
		t.Error("the exported function gave no list")
	}
	if result.Certificate(-1) != nil || result.Certificate(len(f.listed)) != nil {
		t.Error("an index outside the list gave a certificate")
	}
}

func TestACertificateListedTwiceIsReturnedOnce(t *testing.T) {
	f := newListFixture(t)
	twice := testMasterList(t, f.signer, append(f.listed, f.listed[0]), masterListType, 0)

	result, err := verifiedMasterList(twice, f.publisher.cert.Raw, testNow.Unix())

	if err != nil || result.Count() != len(f.listed) {
		t.Fatalf("result = %v, %v", result, err)
	}
}

func TestAChangedListIsRefused(t *testing.T) {
	f := newListFixture(t)
	list := f.list(t)
	// Flip one bit inside the first listed certificate.
	position := bytes.Index(list, f.listed[0].Raw) + 40
	list[position] ^= 1

	refused(t, "changed list", list, f.publisher.cert.Raw, testNow)
}

func TestASignerOfAnotherAuthorityIsRefused(t *testing.T) {
	f := newListFixture(t)
	stranger := newAuthority(t, "Publisher CSCA")
	list := testMasterList(t, newSigner(t, stranger, certOptions{listUsage: true}), f.listed, masterListType, 0)

	refused(t, "signer of a stranger with the publisher's name", list, f.publisher.cert.Raw, testNow)
}

// The publisher's key pair and key identifier under another name: the
// signature of the signer certificate verifies, its issuer name does not match.
func TestASignerNamingAnotherIssuerIsRefused(t *testing.T) {
	f := newListFixture(t)
	shared := f.publisher.priv
	renamed := &testAuthority{shared, testCertificate(t, "Another Name", shared, nil,
		certOptions{authority: true, subjectKeyID: f.publisher.cert.SubjectKeyId})}
	list := testMasterList(t, newSigner(t, renamed, certOptions{listUsage: true}), f.listed, masterListType, 0)

	refused(t, "signer naming another issuer", list, f.publisher.cert.Raw, testNow)
	if _, err := verifiedMasterList(list, renamed.cert.Raw, testNow.Unix()); err != nil {
		t.Errorf("the same list under the issuer it names was refused: %v", err)
	}
}

func TestASignerThatVouchesForItselfIsRefused(t *testing.T) {
	f := newListFixture(t)
	// A self-signed authority with the master list key usage, given as its own issuer.
	priv := testKeyPair(t)
	rogue := &testAuthority{priv, testCertificate(t, "Rogue", priv, nil, certOptions{authority: true, listUsage: true})}
	refused(t, "self-signed signer", testMasterList(t, rogue, f.listed, masterListType, 0), rogue.cert.Raw, testNow)

	// An authority of the publisher signing the list directly is refused too.
	sub := &testAuthority{priv, testCertificate(t, "Sub", priv, f.publisher, certOptions{authority: true, listUsage: true})}
	refused(t, "authority as signer", testMasterList(t, sub, f.listed, masterListType, 0), f.publisher.cert.Raw, testNow)

	// So is a signer whose key pair is the one of a given issuer.
	shared := f.publisher.priv
	samePair := &testAuthority{shared, testCertificate(t, "Signer", shared, f.publisher, certOptions{listUsage: true})}
	refused(t, "signer with the issuer key pair", testMasterList(t, samePair, f.listed, masterListType, 0), f.publisher.cert.Raw, testNow)
}

func TestWithoutAUsableIssuerTheListIsRefused(t *testing.T) {
	f := newListFixture(t)

	refused(t, "no issuer", f.list(t), nil, testNow)
	refused(t, "issuer that is no certificate", f.list(t), []byte{1, 2, 3}, testNow)
	// An issuer that is not an authority: a plain certificate issued under the publisher.
	leaf := newSigner(t, f.publisher, certOptions{})
	list := testMasterList(t, newSigner(t, leaf, certOptions{listUsage: true}), f.listed, masterListType, 0)
	refused(t, "issuer that is not an authority", list, leaf.cert.Raw, testNow)
}

func TestASignerWithoutTheMasterListKeyUsageIsRefused(t *testing.T) {
	f := newListFixture(t)
	list := testMasterList(t, newSigner(t, f.publisher, certOptions{}), f.listed, masterListType, 0)

	refused(t, "signer without the key usage", list, f.publisher.cert.Raw, testNow)
	other := testMasterList(t, newSigner(t, f.publisher, certOptions{otherUsage: true}), f.listed, masterListType, 0)
	refused(t, "signer with another extended key usage", other, f.publisher.cert.Raw, testNow)
}

func TestAnExpiredSignerOrIssuerIsRefused(t *testing.T) {
	f := newListFixture(t)
	expired := newSigner(t, f.publisher, certOptions{listUsage: true, notAfter: testNow.Add(-time.Second)})

	refused(t, "expired signer", testMasterList(t, expired, f.listed, masterListType, 0), f.publisher.cert.Raw, testNow)
	refused(t, "after the validity of both", f.list(t), f.publisher.cert.Raw, testNow.AddDate(1, 2, 0))
	refused(t, "before the validity of both", f.list(t), f.publisher.cert.Raw, testNow.AddDate(0, -2, 0))
	// The issuer alone expired: a signer that outlives it.
	longSigner := newSigner(t, f.publisher, certOptions{listUsage: true, notAfter: testNow.AddDate(3, 0, 0)})
	refused(t, "expired issuer", testMasterList(t, longSigner, f.listed, masterListType, 0), f.publisher.cert.Raw, testNow.AddDate(2, 0, 0))
}

func TestSignedContentThatIsNoMasterListIsRefused(t *testing.T) {
	f := newListFixture(t)

	refused(t, "other content type", testMasterList(t, f.signer, f.listed, []int{1, 2, 840, 113549, 1, 7, 1}, 0), f.publisher.cert.Raw, testNow)
	refused(t, "version 1", testMasterList(t, f.signer, f.listed, masterListType, 1), f.publisher.cert.Raw, testNow)
	refused(t, "empty list", testMasterList(t, f.signer, nil, masterListType, 0), f.publisher.cert.Raw, testNow)
	refused(t, "not a signed object", bytes.Repeat([]byte{7}, 64), f.publisher.cert.Raw, testNow)
	refused(t, "nothing", nil, f.publisher.cert.Raw, testNow)
}

func testZip(t *testing.T, entries map[string][]byte) []byte {
	t.Helper()
	var out bytes.Buffer
	writer := zip.NewWriter(&out)
	for name, content := range entries {
		entry, err := writer.Create(name)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := entry.Write(content); err != nil {
			t.Fatal(err)
		}
	}
	if err := writer.Close(); err != nil {
		t.Fatal(err)
	}
	return out.Bytes()
}

func TestAZipMustHoldExactlyOneList(t *testing.T) {
	f := newListFixture(t)
	list := f.list(t)

	result, err := verifiedMasterList(testZip(t, map[string][]byte{"readme.txt": {1}, "lists/20261001.ML": list}), f.publisher.cert.Raw, testNow.Unix())
	if err != nil || result.Count() != len(f.listed) {
		t.Fatalf("zip with one list: %v, %v", result, err)
	}
	refused(t, "zip without a list", testZip(t, map[string][]byte{"readme.txt": {1}}), f.publisher.cert.Raw, testNow)
	refused(t, "zip with two lists", testZip(t, map[string][]byte{"a.ml": list, "b.ml": list}), f.publisher.cert.Raw, testNow)
	huge := testZip(t, map[string][]byte{"a.ml": list, "padding.bin": make([]byte, maxMasterListBytes+1)})
	refused(t, "zip that unpacks to too much", huge, f.publisher.cert.Raw, testNow)
}

// A list of the size of a published one, with every certificate of another
// authority: accepted under the root of its publisher only, and only while
// its signer is inside its dates.
func TestAWholeListVerifiesUnderItsOwnRootOnly(t *testing.T) {
	publisher, otherRoot := newAuthority(t, "Publisher CSCA"), newAuthority(t, "Another publisher CSCA")
	signer := newSigner(t, publisher, certOptions{listUsage: true})
	key := testKeyPair(t)
	var listed []*x509.Certificate
	for i := 0; i < 120; i++ {
		listed = append(listed, testCertificate(t, fmt.Sprintf("CSCA %03d", i), key, nil, certOptions{authority: true}))
	}
	list := testMasterList(t, signer, listed, masterListType, 0)

	result, err := verifiedMasterList(list, publisher.cert.Raw, testNow.Unix())
	if err != nil {
		t.Fatalf("the list was refused under the root of its publisher: %v", err)
	}
	if result.Count() != len(listed) {
		t.Errorf("count = %d, want %d", result.Count(), len(listed))
	}
	for i, cert := range listed {
		if !bytes.Equal(result.Certificate(i), cert.Raw) {
			t.Fatalf("certificate %d is not the listed one", i)
		}
	}
	refused(t, "list under the root of another publisher", list, otherRoot.cert.Raw, testNow)
	refused(t, "list long after its signer expired", list, publisher.cert.Raw, testNow.AddDate(30, 0, 0))
}

func TestEverySignerIsChecked(t *testing.T) {
	f := newListFixture(t)
	second := newSigner(t, f.publisher, certOptions{listUsage: true})
	two := testMasterListSignedBy(t, []*testAuthority{f.signer, second}, f.listed, masterListType, 0)
	if list, err := verifiedMasterList(two, f.publisher.cert.Raw, testNow.Unix()); err != nil || list.Count() != len(f.listed) {
		t.Fatalf("two good signers: want %d certificates, got %v (%v)", len(f.listed), list, err)
	}

	withoutUsage := newSigner(t, f.publisher, certOptions{})
	refused(t, "a second signer without the key usage",
		testMasterListSignedBy(t, []*testAuthority{f.signer, withoutUsage}, f.listed, masterListType, 0), f.publisher.cert.Raw, testNow)
	elsewhere := newSigner(t, newAuthority(t, "Another CSCA"), certOptions{listUsage: true})
	refused(t, "a second signer issued elsewhere",
		testMasterListSignedBy(t, []*testAuthority{f.signer, elsewhere}, f.listed, masterListType, 0), f.publisher.cert.Raw, testNow)
}
