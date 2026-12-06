package facade

import (
	"errors"
	"fmt"
	"testing"
)

// PACE-CAM proves the chip holds the private key of a public key that comes
// from EF.CardSecurity. The data group hashes do not cover that file and the
// facade does not verify its signature, so a clone can bring its own key
// pair: PACE-CAM on its own must never read as a genuine chip.
func TestPaceCamAloneDoesNotProveTheChip(t *testing.T) {
	dg14 := []byte{0x6E, 0x02, 0x31, 0x00}
	unsupportedKey := fmt.Errorf("[DoActiveAuth] ValidateActiveAuthSignature error: %w",
		errors.New("(ValidateActiveAuthSignature) unsupported SubjectPublicKeyInfo (OID:1.2.3)"))
	noParameters := fmt.Errorf("[DoChipAuth] selectChipAuthParams error: %w", errors.New("no usable key"))
	cases := []struct {
		name              string
		ca, aa            bool
		caErr, aaErr      error
		chip, method, why int
	}{
		{name: "pace-cam alone",
			chip: CheckNotAvailable, method: ChipMethodPaceCam, why: ChipReasonNotVerified},
		{name: "pace-cam and an active authentication that could not run", aaErr: unsupportedKey,
			chip: CheckNotAvailable, method: ChipMethodPaceCam, why: ChipReasonNotVerified},
		{name: "pace-cam and a chip authentication that could not run", caErr: noParameters,
			chip: CheckNotAvailable, method: ChipMethodPaceCam, why: ChipReasonNotVerified},
		{name: "pace-cam and a passed active authentication: active authentication decides", aa: true,
			chip: CheckPassed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "pace-cam and a passed chip authentication: chip authentication decides", ca: true,
			chip: CheckPassed, method: ChipMethodChipAuthentication, why: ChipReasonNone},
	}
	for _, c := range cases {
		chip, method, why := chipVerdict(c.ca, true, c.aa, c.caErr, nil, c.aaErr, dg14, false)
		if chip != c.chip || method != c.method || why != c.why {
			t.Errorf("%s: got (%d, %d, %d), want (%d, %d, %d)", c.name, chip, method, why, c.chip, c.method, c.why)
		}
	}
}
