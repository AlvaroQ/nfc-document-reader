package facade

import (
	"errors"
	"testing"

	"github.com/gmrtd/gmrtd/cms"
)

func TestTheChainVerdictTellsAnUnknownIssuerFromAFailure(t *testing.T) {
	cases := []struct {
		name        string
		err         error
		issuerGiven bool
		status      int
		reason      int
	}{
		{"verified", nil, true, CheckPassed, ChainReasonNone},
		{"issuer not among the anchors", errors.New("[Certificate.Verify] unable to locate parent certificate (SKI:00)"), false, CheckNotAvailable, ChainReasonNoMatchingAnchor},
		{"issuer named, not located", errors.New("[Certificate.Verify] unable to locate parent certificate (SKI:00)"), true, CheckFailed, ChainReasonNone},
		{"issuer named, signature of another key", errors.New("[Certificate.Verify] no valid CA parent found (matchCnt:1,aki:00)"), true, CheckFailed, ChainReasonNone},
		{"an unknown refusal with the issuer given", errors.New("something new"), true, CheckFailed, ChainReasonNone},
		{"outside the validity period", errors.New("[Certificate.Verify] cert validity period error"), true, CheckFailed, ChainReasonNone},
		{"expired, issuer unknown", errors.New("certificate expired"), false, CheckFailed, ChainReasonNone},
	}
	for _, c := range cases {
		if status, reason := chainVerdict(c.err, c.issuerGiven); status != c.status || reason != c.reason {
			t.Errorf("%s: want status %d reason %d, got %d %d", c.name, c.status, c.reason, status, reason)
		}
	}
}

func TestAnIssuerIsGivenWhenAnAnchorCarriesItsName(t *testing.T) {
	f := newListFixture(t)
	signed, err := cms.ParseSignedData(f.list(t))
	if err != nil {
		t.Fatal(err)
	}
	pool := func(certs ...*testAuthority) *cms.GenericCertPool {
		pool := &cms.GenericCertPool{}
		for _, cert := range certs {
			if err := pool.Add(cert.cert.Raw); err != nil {
				t.Fatal(err)
			}
		}
		return pool
	}

	if !issuerGiven(signed, pool(newAuthority(t, "CSCA One"), f.publisher)) {
		t.Error("the issuer is among the anchors and was not found")
	}
	// Same name, another key: the name is what is asked here, the signature decides later.
	if !issuerGiven(signed, pool(newAuthority(t, "Publisher CSCA"))) {
		t.Error("an anchor with the issuer name and another key must count as given")
	}
	if issuerGiven(signed, pool(newAuthority(t, "CSCA One"))) {
		t.Error("no anchor carries the issuer name")
	}
}
