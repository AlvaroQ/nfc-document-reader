package facade

import (
	"errors"
	"fmt"
	"testing"
)

func TestChipVerdict(t *testing.T) {
	failure := errors.New("protocol failed")
	// Texts of gmrtd for what the library could not run: the chip was not asked or gave no wrong answer.
	unsupportedKey := fmt.Errorf("[DoActiveAuth] ValidateActiveAuthSignature error: %w",
		errors.New("(ValidateActiveAuthSignature) unsupported SubjectPublicKeyInfo (OID:1.2.3)"))
	wrongSignature := fmt.Errorf("[DoActiveAuth] ValidateActiveAuthSignature error: %w",
		errors.New("(ValidateActiveAuthSignature) hash mismatch (exp:00,act:01) (Context:x)"))
	noParameters := fmt.Errorf("[DoChipAuth] selectChipAuthParams error: %w", errors.New("no usable key"))
	diffieHellman := fmt.Errorf("[DoChipAuth] executeCA error: %w", errors.New("[executeCA] DH not currently supported (Raw:00)"))
	unknownKeyType := fmt.Errorf("[DoChipAuth] executeCA error: %w", errors.New("[executeCA] unsupported public key type (OID:1.2.3)"))
	dg14 := []byte{0x6E, 0x02, 0x31, 0x00}
	cases := []struct {
		name                 string
		ca, cam, aa          bool
		caErr, camErr, aaErr error
		dg14                 []byte
		keysWithheld         bool
		chip, method, why    int
	}{
		{name: "chip authentication passed", ca: true, dg14: dg14,
			chip: CheckPassed, method: ChipMethodChipAuthentication, why: ChipReasonNone},
		{name: "pace-cam passed, with a key nothing verified", cam: true, dg14: dg14,
			chip: CheckNotAvailable, method: ChipMethodPaceCam, why: ChipReasonNotVerified},
		{name: "active authentication passed", aa: true,
			chip: CheckPassed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "chip authentication failed", caErr: failure, dg14: dg14,
			chip: CheckFailed, method: ChipMethodChipAuthentication, why: ChipReasonNone},
		{name: "pace-cam failed", camErr: failure, dg14: dg14,
			chip: CheckFailed, method: ChipMethodPaceCam, why: ChipReasonNone},
		{name: "active authentication failed", aaErr: failure,
			chip: CheckFailed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "a wrong active authentication signature failed", aaErr: wrongSignature,
			chip: CheckFailed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "a failed active authentication is not hidden by chip authentication", ca: true, aaErr: failure, dg14: dg14,
			chip: CheckFailed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "a failed active authentication is not hidden by pace-cam", cam: true, aaErr: failure, dg14: dg14,
			chip: CheckFailed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "a failed chip authentication is not hidden by active authentication", aa: true, caErr: failure, dg14: dg14,
			chip: CheckFailed, method: ChipMethodChipAuthentication, why: ChipReasonNone},
		{name: "a failed pace-cam is not hidden by chip authentication", ca: true, camErr: failure, dg14: dg14,
			chip: CheckFailed, method: ChipMethodPaceCam, why: ChipReasonNone},
		{name: "an unsupported active authentication key does not hide a passed chip authentication", ca: true, aaErr: unsupportedKey, dg14: dg14,
			chip: CheckPassed, method: ChipMethodChipAuthentication, why: ChipReasonNone},
		{name: "an unsupported active authentication key alone is not checked", aaErr: unsupportedKey,
			chip: CheckNotAvailable, method: ChipMethodNone, why: ChipReasonUnreadable},
		{name: "chip authentication without usable parameters does not hide a passed active authentication", aa: true, caErr: noParameters, dg14: dg14,
			chip: CheckPassed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "chip authentication without usable parameters alone is not checked", caErr: noParameters, dg14: dg14,
			chip: CheckNotAvailable, method: ChipMethodNone, why: ChipReasonUnreadable},
		{name: "a real failure wins over a mechanism that could not run", caErr: noParameters, aaErr: failure, dg14: dg14,
			chip: CheckFailed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "chip authentication over DH does not hide a passed active authentication", aa: true, caErr: diffieHellman, dg14: dg14,
			chip: CheckPassed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
		{name: "chip authentication over DH alone is not checked", caErr: diffieHellman, dg14: dg14,
			chip: CheckNotAvailable, method: ChipMethodNone, why: ChipReasonUnreadable},
		{name: "chip authentication with an unknown key type alone is not checked", caErr: unknownKeyType, dg14: dg14,
			chip: CheckNotAvailable, method: ChipMethodNone, why: ChipReasonUnreadable},
		{name: "nothing offered",
			chip: CheckNotAvailable, method: ChipMethodNone, why: ChipReasonNotOffered},
		{name: "security file without a mechanism that ran", dg14: dg14,
			chip: CheckNotAvailable, method: ChipMethodNone, why: ChipReasonNotOffered},
		{name: "unreadable security file", dg14: []byte{0x6E, 0x05, 0x01},
			chip: CheckNotAvailable, method: ChipMethodNone, why: ChipReasonUnreadable},
		// The signed list names a key file and the chip would not give it: a copy hiding
		// its keys must not look like a document that has none.
		{name: "a listed key file was withheld", keysWithheld: true,
			chip: CheckNotAvailable, method: ChipMethodNone, why: ChipReasonUnreadable},
		{name: "one key file withheld, chip authentication passed with the other", ca: true, dg14: dg14, keysWithheld: true,
			chip: CheckPassed, method: ChipMethodChipAuthentication, why: ChipReasonNone},
		{name: "one key file withheld, active authentication failed with the other", aaErr: failure, keysWithheld: true,
			chip: CheckFailed, method: ChipMethodActiveAuthentication, why: ChipReasonNone},
	}
	for _, c := range cases {
		chip, method, why := chipVerdict(c.ca, c.cam, c.aa, c.caErr, c.camErr, c.aaErr, c.dg14, c.keysWithheld)
		if chip != c.chip || method != c.method || why != c.why {
			t.Errorf("%s: got (%d, %d, %d), want (%d, %d, %d)", c.name, chip, method, why, c.chip, c.method, c.why)
		}
	}
}
