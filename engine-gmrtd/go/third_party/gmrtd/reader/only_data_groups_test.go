package reader

import (
	"slices"
	"testing"

	"github.com/gmrtd/gmrtd/document"
	"github.com/gmrtd/gmrtd/iso7816"
)

// A chip that has no file: it records which files were selected.
type selectRecorder struct{ selected []int }

func (c *selectRecorder) Transceive(cla int, ins int, p1 int, p2 int, data []byte, le int, encodedData []byte) []byte {
	if ins == 0xA4 && len(data) == 2 {
		c.selected = append(c.selected, int(data[0])<<8|int(data[1]))
	}
	return []byte{0x6A, 0x82}
}

func selectedFor(t *testing.T, listed []int, configure func(*Reader)) []int {
	t.Helper()
	chip := &selectRecorder{}
	reader := NewReader(nil, iso7816.NewNfcSession(chip), nil)
	configure(reader)
	state := &ReaderState{docEx: &document.DocumentEx{}}
	object := &document.LDSSecurityObject{}
	for _, dg := range listed {
		object.DataGroupHashValues = append(object.DataGroupHashValues, document.DataGroupHash{DataGroupNumber: dg})
	}
	state.docEx.Document.Mf.Lds1.Sod = &document.SOD{LdsSecurityObject: object}
	if err := readLDS1dgs(reader, state); err != nil {
		t.Fatal(err)
	}
	return chip.selected
}

// Not upstream: see PATCHES.md of the project that holds this copy.
func TestOnlyTheDataGroupsAskedForAreSelected(t *testing.T) {
	listed := []int{1, 2, 7, 11, 12, 13, 14, 15, 16}

	got := selectedFor(t, listed, func(r *Reader) { r.OnlyDataGroups([]int{1, 14, 15}) })
	if want := []int{0x0101, 0x010E, 0x010F}; !slices.Equal(got, want) {
		t.Errorf("selected %04x, want %04x", got, want)
	}

	got = selectedFor(t, listed, func(r *Reader) { r.OnlyDataGroups(nil) })
	if len(got) != 0 {
		t.Errorf("selected %04x, want none", got)
	}
}

// Not upstream: the behaviour of gmrtd without the patch is kept when OnlyDataGroups is not called.
func TestWithoutAListEveryListedDataGroupIsStillSelected(t *testing.T) {
	listed := []int{1, 2, 7, 11, 12, 13, 14, 15, 16}

	got := selectedFor(t, listed, func(*Reader) {})
	if want := []int{0x0101, 0x0102, 0x0107, 0x010B, 0x010C, 0x010D, 0x010E, 0x010F, 0x0110}; !slices.Equal(got, want) {
		t.Errorf("selected %04x, want %04x", got, want)
	}

	got = selectedFor(t, listed, func(r *Reader) { r.SkipImages() })
	if want := []int{0x0101, 0x010B, 0x010C, 0x010D, 0x010E, 0x010F, 0x0110}; !slices.Equal(got, want) {
		t.Errorf("without images: selected %04x, want %04x", got, want)
	}
}
