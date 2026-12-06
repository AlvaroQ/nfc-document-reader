package facade

import (
	"crypto/sha256"
	"encoding/asn1"
	"slices"
	"testing"

	"github.com/gmrtd/gmrtd/cms"
	"github.com/gmrtd/gmrtd/document"
)

func TestWithheldIsWhatIsListedAskedForAndNotGiven(t *testing.T) {
	asked := map[int]bool{1: true, 14: true, 15: true}
	cases := []struct {
		name   string
		listed []int
		files  map[int][]byte
		want   []int
	}{
		{"everything asked for was given", []int{1, 2, 14}, map[int][]byte{1: {1}, 14: {1}}, nil},
		{"a key file is listed and was not given", []int{1, 14, 15}, map[int][]byte{1: {1}, 15: {1}}, []int{14}},
		{"both key files and the holder data were not given", []int{1, 14, 15}, map[int][]byte{}, []int{1, 14, 15}},
		{"a file nobody asked for is not withheld", []int{1, 2, 3, 11}, map[int][]byte{1: {1}}, nil},
		{"a file that is not listed is not withheld", []int{1}, map[int][]byte{1: {1}}, nil},
		{"nothing listed", nil, map[int][]byte{}, nil},
	}
	for _, c := range cases {
		if got := withheld(c.listed, asked, c.files); !slices.Equal(got, c.want) {
			t.Errorf("%s: got %v, want %v", c.name, got, c.want)
		}
	}
}

// A document whose signed list names DG1 and DG14, read with or without DG14.
func listedDocument(t *testing.T, withDg14 bool) *document.Document {
	t.Helper()
	dg1, dg14 := []byte{0x61, 0x01, 0x00}, []byte{0x6E, 0x02, 0x31, 0x00}
	hash := func(data []byte) []byte { sum := sha256.Sum256(data); return sum[:] }
	doc := &document.Document{}
	doc.Mf.Lds1.Sod = &document.SOD{
		SD: signedBy(t, newAuthority(t, "Issuer")),
		LdsSecurityObject: &document.LDSSecurityObject{
			HashAlgorithm: cms.AlgorithmIdentifier{Algorithm: asn1.ObjectIdentifier{2, 16, 840, 1, 101, 3, 4, 2, 1}},
			DataGroupHashValues: []document.DataGroupHash{
				{DataGroupNumber: 1, DataGroupHashValue: hash(dg1)},
				{DataGroupNumber: 14, DataGroupHashValue: hash(dg14)},
			},
		},
	}
	doc.Mf.Lds1.Dg1 = &document.DG1{RawData: dg1}
	if withDg14 {
		doc.Mf.Lds1.Dg14 = &document.DG14{RawData: dg14}
	}
	return doc
}

func TestADataGroupTheSignedListNamesAndTheChipWithholdsFailsTheHashes(t *testing.T) {
	asked := map[int]bool{1: true, 14: true, 15: true}

	whole := &Result{}
	whole.fillDocument(listedDocument(t, true), asked, &cms.GenericCertPool{})
	if whole.hashes != CheckPassed {
		t.Errorf("every listed file given: hashes %d, want passed", whole.hashes)
	}

	hidden := &Result{}
	hidden.fillDocument(listedDocument(t, false), asked, &cms.GenericCertPool{})
	if hidden.hashes != CheckFailed {
		t.Errorf("DG14 listed and not given: hashes %d, want failed", hidden.hashes)
	}
	if !hidden.keysWithheld {
		t.Error("DG14 listed and not given: the key file is not reported as withheld")
	}

	// A file the read did not ask for is no failure: it was never requested from the chip.
	notAsked := &Result{}
	notAsked.fillDocument(listedDocument(t, false), map[int]bool{1: true}, &cms.GenericCertPool{})
	if notAsked.hashes != CheckPassed || notAsked.keysWithheld {
		t.Errorf("DG14 not asked for: hashes %d, withheld %t", notAsked.hashes, notAsked.keysWithheld)
	}
}
