package brainpool

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"math/big"
	"testing"
)

// RFC 5639 pairs each curve with a twist through a value whose fourth power
// is -3/A, so -3/A is a square: a wrong A, B, x or y breaks it.
func TestTheCoefficientHasTheShapeRFC5639Gives(t *testing.T) {
	for bits, get := range curves {
		params := get().Params()
		p := params.P
		a := new(big.Int).Mul(params.Gy, params.Gy)
		cube := new(big.Int).Exp(params.Gx, big.NewInt(3), p)
		a.Sub(a, cube).Sub(a, params.B).Mul(a, new(big.Int).ModInverse(params.Gx, p)).Mod(a, p)
		if a.Cmp(hex(t, rfc5639[bits][1])) != 0 {
			t.Errorf("P%dr1: A does not follow from the base point and B", bits)
		}
		ratio := new(big.Int).Mul(big.NewInt(-3), new(big.Int).ModInverse(a, p))
		if big.Jacobi(ratio.Mod(ratio, p), p) != 1 {
			t.Errorf("P%dr1: -3/A is not a square", bits)
		}
	}
}

func TestInputsOutOfTheUsualShapeGiveTheSameResult(t *testing.T) {
	zero := new(big.Int)
	for bits, get := range curves {
		curve := get()
		params := curve.Params()
		gx, gy, p := params.Gx, params.Gy, params.P
		bigX, bigY := new(big.Int).Add(gx, p), new(big.Int).Add(gy, p)
		if x, y := curve.Add(bigX, gy, zero, zero); !same(x, y, gx, gy) {
			t.Errorf("P%dr1: a coordinate that is not reduced changes a sum", bits)
		}
		twoX, twoY := curve.Double(gx, gy)
		for name, c := range map[string][2]*big.Int{
			"not reduced": {bigX, bigY}, "off the curve": {big.NewInt(1), big.NewInt(1)}, "missing": {nil, nil},
		} {
			if x, y := curve.ScalarMult(c[0], c[1], []byte{1}); !isInfinity(x, y) {
				t.Errorf("P%dr1: a point %s is multiplied", bits, name)
			}
		}
		if x, y := curve.Add(twoX, twoY, gx, new(big.Int).Sub(p, gy)); !same(x, y, gx, gy) {
			t.Errorf("P%dr1: 2G - G is not G", bits)
		}
		// A scalar far above q, with leading zero bytes: q·2^900 + 5 is 5 mod q.
		large := new(big.Int).Lsh(params.N, 900)
		large.Add(large, big.NewInt(5))
		fiveX, fiveY := curve.ScalarBaseMult([]byte{5})
		if x, y := curve.ScalarBaseMult(append(make([]byte, 10), large.Bytes()...)); !same(x, y, fiveX, fiveY) {
			t.Errorf("P%dr1: a scalar above q is not taken modulo q", bits)
		}
	}
}

func TestAResultSharesNoMemoryWithTheCurve(t *testing.T) {
	for bits, get := range curves {
		curve := get()
		wantX := new(big.Int).Set(curve.Params().Gx)
		for _, result := range [][2]*big.Int{
			pair(curve.ScalarBaseMult([]byte{1})),
			pair(curve.Add(curve.Params().Gx, curve.Params().Gy, new(big.Int), new(big.Int))),
			pair(curve.ScalarMult(curve.Params().Gx, curve.Params().Gy, []byte{1})),
		} {
			result[0].SetInt64(9)
			result[1].SetInt64(9)
		}
		if curve.Params().Gx.Cmp(wantX) != 0 {
			t.Errorf("P%dr1: changing a result changed the base point", bits)
		}
	}
}

func pair(x, y *big.Int) [2]*big.Int { return [2]*big.Int{x, y} }

func TestTheStandardLibraryChecksAPointThroughTheCurve(t *testing.T) {
	for bits, get := range curves {
		curve := get()
		x, y := curve.ScalarBaseMult([]byte{7})
		encoded := elliptic.Marshal(curve, x, y)
		if gotX, gotY := elliptic.Unmarshal(curve, encoded); gotX == nil || !same(gotX, gotY, x, y) {
			t.Fatalf("P%dr1: an encoded point does not decode to itself", bits)
		}
		encoded[len(encoded)-1] ^= 1
		if gotX, _ := elliptic.Unmarshal(curve, encoded); gotX != nil {
			t.Errorf("P%dr1: a point off the curve is decoded", bits)
		}
		forged := &ecdsa.PublicKey{Curve: curve, X: big.NewInt(1), Y: big.NewInt(1)}
		if ecdsa.Verify(forged, make([]byte, 32), big.NewInt(1), big.NewInt(1)) {
			t.Errorf("P%dr1: a signature verifies with a key that is not on the curve", bits)
		}
	}
}
