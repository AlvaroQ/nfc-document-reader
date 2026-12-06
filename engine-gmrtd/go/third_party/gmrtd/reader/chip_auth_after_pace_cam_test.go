package reader

import (
	"testing"

	"github.com/gmrtd/gmrtd/document"
)

// Not upstream: see PATCHES.md of the project that holds this copy.
func TestChipAuthStillRunsAfterPaceCam(t *testing.T) {
	passed, failed := true, false
	cases := []struct {
		name    string
		aa, cam *bool
		want    bool
	}{
		{"nothing ran", nil, nil, true},
		{"pace-cam passed", nil, &passed, true},
		{"pace-cam failed", nil, &failed, true},
		{"active authentication passed", &passed, nil, false},
		{"active authentication failed", &failed, nil, true},
		{"both passed", &passed, &passed, false},
	}
	for _, c := range cases {
		var session document.Session
		if c.aa != nil {
			session.ActiveAuthResult = &document.ActiveAuthResult{Success: *c.aa}
		}
		if c.cam != nil {
			session.PaceCamResult = &document.PaceCamResult{Success: *c.cam}
		}
		if got := chipAuthStillNeeded(&session); got != c.want {
			t.Errorf("%s: got %t, want %t", c.name, got, c.want)
		}
	}
}
