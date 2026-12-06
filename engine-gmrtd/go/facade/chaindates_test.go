package facade

import (
	"crypto/x509"
	"testing"
	"time"

	"github.com/gmrtd/gmrtd/cms"
)

func signedBy(t *testing.T, signer *testAuthority) *cms.SignedData {
	t.Helper()
	signed, err := cms.ParseSignedData(testMasterList(t, signer, []*x509.Certificate{signer.cert}, masterListType, 0))
	if err != nil {
		t.Fatal(err)
	}
	return signed
}

func anchorPool(t *testing.T, certs ...*testAuthority) *cms.GenericCertPool {
	t.Helper()
	pool := &cms.GenericCertPool{}
	for _, cert := range certs {
		if err := pool.Add(cert.cert.Raw); err != nil {
			t.Fatal(err)
		}
	}
	return pool
}

func TestACertificateOutsideItsDatesTodayIsReportedOnlyAfterTheIssuerSignatureHolds(t *testing.T) {
	authority := newAuthority(t, "Issuing CSCA")
	signer := newSigner(t, authority, certOptions{})
	longLived := newSigner(t, authority, certOptions{notAfter: testNow.AddDate(10, 0, 0)})
	afterExpiry := testNow.AddDate(2, 0, 0)

	cases := []struct {
		name   string
		signed *cms.SignedData
		now    time.Time
		status int
		reason int
	}{
		{"inside its dates", signedBy(t, signer), testNow, CheckPassed, ChainReasonNone},
		{"the last moment of its dates", signedBy(t, signer), signer.cert.NotAfter, CheckPassed, ChainReasonNone},
		{"signer expired", signedBy(t, signer), afterExpiry, CheckFailed, ChainReasonNotValid},
		{"signer not yet valid", signedBy(t, signer), testNow.AddDate(-1, 0, 0), CheckFailed, ChainReasonNotValid},
		{"authority expired, signer still inside its dates", signedBy(t, longLived), afterExpiry, CheckFailed, ChainReasonNotValid},
	}
	for _, c := range cases {
		if status, reason, _ := chainCheck(c.signed, anchorPool(t, authority), c.now); status != c.status || reason != c.reason {
			t.Errorf("%s: want status %d reason %d, got %d %d", c.name, c.status, c.reason, status, reason)
		}
	}
}

func TestAnExpiredCertificateNobodyVouchedForIsNeverReportedAsExpired(t *testing.T) {
	authority := newAuthority(t, "Issuing CSCA")
	afterExpiry := testNow.AddDate(2, 0, 0)

	// A forger's authority with the name of the real one, and with its key identifier too.
	sameName := newAuthority(t, "Issuing CSCA")
	sameNameAndKeyID := &testAuthority{testKeyPair(t), nil}
	sameNameAndKeyID.cert = testCertificate(t, "Issuing CSCA", sameNameAndKeyID.priv, nil,
		certOptions{authority: true, subjectKeyID: authority.cert.SubjectKeyId})
	for name, forged := range map[string]*testAuthority{"same name": sameName, "same name and key identifier": sameNameAndKeyID} {
		status, reason, _ := chainCheck(signedBy(t, newSigner(t, forged, certOptions{})), anchorPool(t, authority), afterExpiry)
		if status != CheckFailed || reason != ChainReasonNone {
			t.Errorf("%s: want a plain failure, got status %d reason %d", name, status, reason)
		}
	}

	unknown := newAuthority(t, "Another CSCA")
	status, reason, _ := chainCheck(signedBy(t, newSigner(t, unknown, certOptions{})), anchorPool(t, authority), afterExpiry)
	if status != CheckNotAvailable || reason != ChainReasonNoMatchingAnchor {
		t.Errorf("unknown issuer: want not available, got status %d reason %d", status, reason)
	}
}
