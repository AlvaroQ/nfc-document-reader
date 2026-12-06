package facade

import "testing"

// The mobile binding hands over a byte slice that is valid only during the
// call: an anchor must not keep pointing into it.
func TestAnAnchorOutlivesTheBufferItCameIn(t *testing.T) {
	authority := newAuthority(t, "Test Authority")
	buffer := append([]byte(nil), authority.cert.Raw...)
	reader := NewReader(nil, nil)
	if err := reader.AddTrustAnchor(buffer); err != nil {
		t.Fatal(err)
	}
	for i := range buffer {
		buffer[i] = 0
	}

	kept := reader.anchors.All()
	if len(kept) != 1 {
		t.Fatalf("anchors: %d", len(kept))
	}
	if got := kept[0].Info().Subject; got != "CN=Test Authority, C=UT" {
		t.Errorf("subject after the buffer was reused: %q", got)
	}
	if len(reader.anchors.BySKI(authority.cert.SubjectKeyId)) != 1 {
		t.Error("the anchor is no longer found by its key identifier")
	}
}
