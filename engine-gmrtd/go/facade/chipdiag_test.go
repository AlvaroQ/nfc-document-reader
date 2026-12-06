package facade

import (
	"encoding/asn1"
	"errors"
	"math/big"
	"strings"
	"testing"
)

func TestFailureShapeKeepsStagesAndStatusWordsAndDropsEverythingElse(t *testing.T) {
	err := errors.New("[doCaEcdh] MSE:Set AT failed (Status:6a80) rspBytes:0102030405060708A1B2C3D4 holder ERIKSSON")
	got := failureShape(err)
	want := "[doCaEcdh] 'MSE:Set AT failed' sw=6A80"
	if got != want {
		t.Fatalf("got %q, want %q", got, want)
	}
	if failureShape(errors.New("0102030405060708A1B2C3D4 something new")) != "unrecognised" {
		t.Fatal("an unknown text must not leave the facade")
	}
	if failureShape(nil) != "none" {
		t.Fatal("no error is 'none'")
	}
}

func TestSecurityInfosListsIdentifiersAndTheCurveButNoKey(t *testing.T) {
	oid := func(ids ...int) asn1.ObjectIdentifier { return ids }
	must := func(v any, params string) []byte {
		b, err := asn1.MarshalWithParams(v, params)
		if err != nil {
			t.Fatal(err)
		}
		return b
	}
	type fieldID struct {
		Type  asn1.ObjectIdentifier
		Prime *big.Int
	}
	type ecParameters struct {
		Version int
		Field   fieldID
		Rest    []byte
	}
	type algorithm struct {
		ID     asn1.ObjectIdentifier
		Params ecParameters
	}
	type keyInfo struct {
		Algorithm algorithm
		Key       asn1.BitString
	}
	type publicKeyInfo struct {
		Protocol asn1.ObjectIdentifier
		Key      keyInfo
		KeyID    int
	}
	type chipAuthInfo struct {
		Protocol asn1.ObjectIdentifier
		Version  int
		KeyID    int
	}
	prime, _ := new(big.Int).SetString("A9FB57DBA1EEA9BC3E660A909D838D726E3BF623D52620282013481D1F6E5377", 16)
	secret := []byte{0x04, 0xDE, 0xAD, 0xBE, 0xEF, 0xDE, 0xAD, 0xBE, 0xEF}
	key := publicKeyInfo{
		Protocol: oid(0, 4, 0, 127, 0, 7, 2, 2, 1, 2),
		Key: keyInfo{
			Algorithm: algorithm{ID: oid(1, 2, 840, 10045, 2, 1), Params: ecParameters{Version: 1, Field: fieldID{oid(1, 2, 840, 10045, 1, 1), prime}, Rest: secret}},
			Key:       asn1.BitString{Bytes: secret, BitLength: len(secret) * 8},
		},
		KeyID: 7,
	}
	info := chipAuthInfo{Protocol: oid(0, 4, 0, 127, 0, 7, 2, 2, 3, 2, 2), Version: 1, KeyID: 7}
	set := must([]asn1.RawValue{{FullBytes: must(key, "")}, {FullBytes: must(info, "")}}, "set")
	dg14 := must(asn1.RawValue{Class: asn1.ClassApplication, Tag: 14, IsCompound: true, Bytes: set}, "")

	got := securityInfos(dg14)
	// DER sorts the members of a set, so the shorter entry comes first.
	want := "0.4.0.127.0.7.2.2.3.2.2 int=1 int=7; " +
		"0.4.0.127.0.7.2.2.1.2 key{1.2.840.10045.2.1 explicit field=1.2.840.10045.1.1 p=256bit A9FB57DB..} int=7"
	if got != want {
		t.Fatalf("got  %q\nwant %q", got, want)
	}
	if strings.Contains(strings.ToUpper(got), "DEADBEEF") {
		t.Fatal("key bytes leaked")
	}
	if securityInfos(nil) != "absent" || securityInfos([]byte{1, 2, 3}) == "" {
		t.Fatal("absent and broken files must still give a text")
	}
}
