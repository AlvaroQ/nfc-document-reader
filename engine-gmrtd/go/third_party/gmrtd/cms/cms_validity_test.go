package cms

import (
	"encoding/asn1"
	"testing"
	"time"
)

func TestValidityParse(t *testing.T) {
	t.Parallel()

	testCases := []struct {
		name      string
		notBefore asn1.RawValue
		notAfter  asn1.RawValue
		wantErr   bool
		wantNB    time.Time
		wantNA    time.Time
	}{
		{
			name:      "UTCTime",
			notBefore: mustMarshalTime(t, time.Date(2023, 1, 4, 6, 4, 42, 0, time.UTC)),
			notAfter:  mustMarshalTime(t, time.Date(2033, 7, 4, 23, 59, 59, 0, time.UTC)),
			wantNB:    time.Date(2023, 1, 4, 6, 4, 42, 0, time.UTC),
			wantNA:    time.Date(2033, 7, 4, 23, 59, 59, 0, time.UTC),
		},
		{
			name:      "GeneralizedTime",
			notBefore: mustMarshalTime(t, time.Date(2050, 3, 15, 12, 0, 0, 0, time.UTC)),
			notAfter:  mustMarshalTime(t, time.Date(2060, 6, 30, 23, 59, 59, 0, time.UTC)),
			wantNB:    time.Date(2050, 3, 15, 12, 0, 0, 0, time.UTC),
			wantNA:    time.Date(2060, 6, 30, 23, 59, 59, 0, time.UTC),
		},
		{
			name:      "invalid NotBefore",
			notBefore: asn1.RawValue{FullBytes: []byte{0x00}},
			notAfter:  mustMarshalTime(t, time.Date(2033, 1, 1, 0, 0, 0, 0, time.UTC)),
			wantErr:   true,
		},
		{
			name:      "invalid NotAfter",
			notBefore: mustMarshalTime(t, time.Date(2023, 1, 1, 0, 0, 0, 0, time.UTC)),
			notAfter:  asn1.RawValue{FullBytes: []byte{0x00}},
			wantErr:   true,
		},
	}

	for _, tc := range testCases {
		t.Run(tc.name, func(t *testing.T) {
			v := Validity{NotBefore: tc.notBefore, NotAfter: tc.notAfter}
			nb, na, err := v.Parse()
			if tc.wantErr {
				if err == nil {
					t.Fatal("expected error, got nil")
				}
				return
			}
			if err != nil {
				t.Fatalf("unexpected error: %v", err)
			}
			if !nb.Equal(tc.wantNB) {
				t.Errorf("NotBefore: got %v, want %v", nb, tc.wantNB)
			}
			if !na.Equal(tc.wantNA) {
				t.Errorf("NotAfter: got %v, want %v", na, tc.wantNA)
			}
		})
	}
}

func mustMarshalTime(t *testing.T, tm time.Time) asn1.RawValue {
	t.Helper()
	data, err := asn1.Marshal(tm)
	if err != nil {
		t.Fatalf("failed to marshal time %v: %v", tm, err)
	}
	var raw asn1.RawValue
	if _, err := asn1.Unmarshal(data, &raw); err != nil {
		t.Fatalf("failed to unmarshal raw value: %v", err)
	}
	return raw
}
