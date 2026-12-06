package facade

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
)

// The verdicts read gmrtd's errors by their text (chainErrorMark,
// signerCertificateErrorMark, couldNotRunMarks and the two words chainVerdict
// looks for). These tests pin each text to the place in the gmrtd copy that
// says it: a new gmrtd version that rewords one fails here, before a verdict
// changes without notice.

const gmrtdCopy = "../third_party/gmrtd"

// pinnedGmrtdVersion is the version the texts below were read in.
const pinnedGmrtdVersion = "v1.10.0"

// One entry per text: the mark the facade looks for, and the message of gmrtd
// that carries it, as written in the file that returns it.
var gmrtdTexts = []struct {
	mark, file, message string
}{
	{chainErrorMark, "cms/cms.go", `"[Verify] cert.Verify error: %w"`},
	{signerCertificateErrorMark, "cms/cms.go", `"[Verify] DS cert %w"`},
	{"validity", "cms/cms.go", `"validity parse error: %w"`},
	{"expired", "cms/cms.go", `"expired (notAfter: %s, refTime: %s)"`},
	{"selectChipAuthParams error", "chipauth/chip_auth.go", `"[DoChipAuth] selectChipAuthParams error: %w"`},
	{"DH not currently supported", "chipauth/chip_auth.go", `"[executeCA] DH not currently supported (Raw:%x)"`},
	{"[executeCA] unsupported public key type", "chipauth/chip_auth.go", `"[executeCA] unsupported public key type (OID:%s)"`},
	{"Asn1decodeSubjectPublicKeyInfo error", "activeauth/active_auth.go", `"[ValidateActiveAuthSignature]Asn1decodeSubjectPublicKeyInfo error: %w"`},
	{"unsupported SubjectPublicKeyInfo", "activeauth/active_auth.go", `"(ValidateActiveAuthSignature) unsupported SubjectPublicKeyInfo (OID:%s)"`},
	{"RsaPubKey error", "activeauth/active_auth.go", `"(ValidateActiveAuthSignature) RsaPubKey error: %w"`},
	{"EcCurveAndPubKey error", "chipauth/chip_auth.go", `"[doCaEcdh] EcCurveAndPubKey error: %w"`},
	{"EcCurveAndPubKey error", "activeauth/active_auth.go", `"(ValidateActiveAuthSignature) EcCurveAndPubKey error: %w"`},
}

func TestGmrtdStillSaysTheTextsTheVerdictsRead(t *testing.T) {
	for _, pin := range gmrtdTexts {
		t.Run(pin.mark+" in "+pin.file, func(t *testing.T) {
			message, err := strconv.Unquote(pin.message)
			if err != nil {
				t.Fatalf("message is not a Go string: %v", err)
			}
			if !strings.Contains(message, pin.mark) {
				t.Fatalf("the message %s does not carry the mark %q", pin.message, pin.mark)
			}
			source, err := os.ReadFile(filepath.Join(gmrtdCopy, filepath.FromSlash(pin.file)))
			if err != nil {
				t.Fatalf("gmrtd source not read: %v", err)
			}
			if !strings.Contains(string(source), pin.message) {
				t.Errorf("gmrtd no longer says %s in %s: read the verdict that looks for %q again", pin.message, pin.file, pin.mark)
			}
		})
	}
}

// A mark without a pinned text would change its verdict unnoticed.
func TestEveryMarkTheVerdictsReadIsPinned(t *testing.T) {
	marks := append([]string{chainErrorMark, signerCertificateErrorMark, "validity", "expired"}, couldNotRunMarks...)
	for _, mark := range marks {
		pinned := false
		for _, pin := range gmrtdTexts {
			pinned = pinned || pin.mark == mark
		}
		if !pinned {
			t.Errorf("no pinned gmrtd text for the mark %q", mark)
		}
	}
}

// The texts were read in one gmrtd version: a new one means reading them again.
func TestTheTextsWerePinnedForTheGmrtdVersionInUse(t *testing.T) {
	mod, err := os.ReadFile("../go.mod")
	if err != nil {
		t.Fatalf("go.mod not read: %v", err)
	}
	if want := "github.com/gmrtd/gmrtd " + pinnedGmrtdVersion; !strings.Contains(string(mod), want) {
		t.Errorf("go.mod does not require %q: check every text in gmrtdTexts against the new version, then update pinnedGmrtdVersion", want)
	}
}
