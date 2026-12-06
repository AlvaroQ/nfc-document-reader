package brainpool

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"math/big"
	"testing"
)

var curves = map[int]func() elliptic.Curve{
	160: P160r1, 192: P192r1, 224: P224r1, 256: P256r1, 320: P320r1, 384: P384r1, 512: P512r1,
}

func hex(t *testing.T, text string) *big.Int {
	t.Helper()
	n, ok := new(big.Int).SetString(text, 16)
	if !ok {
		t.Fatalf("not a number: %q", text)
	}
	return n
}

func same(x1, y1, x2, y2 *big.Int) bool { return x1.Cmp(x2) == 0 && y1.Cmp(y2) == 0 }

func isInfinity(x, y *big.Int) bool { return x.Sign() == 0 && y.Sign() == 0 }

// reference is the textbook affine arithmetic, written apart from the
// package: nil is the point at infinity.
type point struct{ x, y *big.Int }

func referenceAdd(p, q *point, a, prime *big.Int) *point {
	if p == nil {
		return q
	}
	if q == nil {
		return p
	}
	slope := new(big.Int)
	if p.x.Cmp(q.x) == 0 {
		if new(big.Int).Mod(new(big.Int).Add(p.y, q.y), prime).Sign() == 0 {
			return nil
		}
		slope.Mul(p.x, p.x).Mul(slope, big.NewInt(3)).Add(slope, a)
		slope.Mul(slope, new(big.Int).ModInverse(new(big.Int).Lsh(p.y, 1), prime))
	} else {
		slope.Sub(q.y, p.y)
		slope.Mul(slope, new(big.Int).ModInverse(new(big.Int).Mod(new(big.Int).Sub(q.x, p.x), prime), prime))
	}
	slope.Mod(slope, prime)
	x := new(big.Int).Mul(slope, slope)
	x.Sub(x, p.x).Sub(x, q.x).Mod(x, prime)
	y := new(big.Int).Sub(p.x, x)
	y.Mul(y, slope).Sub(y, p.y).Mod(y, prime)
	return &point{x, y}
}

func referenceMult(k *big.Int, p *point, a, prime *big.Int) *point {
	var result *point
	for i := k.BitLen() - 1; i >= 0; i-- {
		result = referenceAdd(result, result, a, prime)
		if k.Bit(i) == 1 {
			result = referenceAdd(result, p, a, prime)
		}
	}
	return result
}

func TestTheParametersAreThoseOfRFC5639(t *testing.T) {
	for bits, get := range curves {
		want := rfc5639[bits]
		params := get().Params()
		got := []*big.Int{params.P, nil, params.B, params.Gx, params.Gy, params.N}
		for i, name := range []string{"p", "A", "B", "x", "y", "q"} {
			if got[i] != nil && got[i].Cmp(hex(t, want[i])) != 0 {
				t.Errorf("P%dr1: %s is not the value of RFC 5639", bits, name)
			}
		}
		if params.BitSize != bits || params.P.BitLen() != bits || params.N.BitLen() != bits {
			t.Errorf("P%dr1: bit size %d, p %d bits, q %d bits", bits, params.BitSize, params.P.BitLen(), params.N.BitLen())
		}
		if !params.P.ProbablyPrime(32) || !params.N.ProbablyPrime(32) {
			t.Errorf("P%dr1: p or q is not prime", bits)
		}
		// p = 3 mod 4 and q < p, as the generation method of RFC 5639 requires.
		if params.P.Bit(0) != 1 || params.P.Bit(1) != 1 || params.N.Cmp(params.P) >= 0 {
			t.Errorf("P%dr1: p or q does not have the shape RFC 5639 gives", bits)
		}
	}
}

func TestTheBasePointHasTheOrderOfTheCurve(t *testing.T) {
	for bits, get := range curves {
		curve := get()
		params := curve.Params()
		if !curve.IsOnCurve(params.Gx, params.Gy) {
			t.Fatalf("P%dr1: the base point is not on the curve", bits)
		}
		if x, y := curve.ScalarBaseMult(params.N.Bytes()); !isInfinity(x, y) {
			t.Errorf("P%dr1: q times the base point is not the point at infinity", bits)
		}
		// (q-1)G is -G, and (q+1)G is G again.
		minusOne := new(big.Int).Sub(params.N, big.NewInt(1))
		x, y := curve.ScalarBaseMult(minusOne.Bytes())
		if !same(x, new(big.Int).Sub(params.P, y), params.Gx, params.Gy) {
			t.Errorf("P%dr1: (q-1)G is not -G", bits)
		}
		plusOne := new(big.Int).Add(params.N, big.NewInt(1))
		if x, y := curve.ScalarBaseMult(plusOne.Bytes()); !same(x, y, params.Gx, params.Gy) {
			t.Errorf("P%dr1: (q+1)G is not G", bits)
		}
	}
}

func agree(t *testing.T, vectors []agreement) {
	t.Helper()
	for _, v := range vectors {
		curve := curves[v.bits]()
		dA, dB := hex(t, v.dA).Bytes(), hex(t, v.dB).Bytes()
		xA, yA, xB, yB, xZ, yZ := hex(t, v.xA), hex(t, v.yA), hex(t, v.xB), hex(t, v.yB), hex(t, v.xZ), hex(t, v.yZ)
		if x, y := curve.ScalarBaseMult(dA); !same(x, y, xA, yA) {
			t.Errorf("%s P%dr1: the public key of A is wrong", v.source, v.bits)
		}
		if x, y := curve.ScalarBaseMult(dB); !same(x, y, xB, yB) {
			t.Errorf("%s P%dr1: the public key of B is wrong", v.source, v.bits)
		}
		if x, y := curve.ScalarMult(xB, yB, dA); !same(x, y, xZ, yZ) {
			t.Errorf("%s P%dr1: the shared point computed by A is wrong", v.source, v.bits)
		}
		if x, y := curve.ScalarMult(xA, yA, dB); !same(x, y, xZ, yZ) {
			t.Errorf("%s P%dr1: the shared point computed by B is wrong", v.source, v.bits)
		}
		if !curve.IsOnCurve(xA, yA) || !curve.IsOnCurve(xZ, yZ) {
			t.Errorf("%s P%dr1: a point of the vector is reported off the curve", v.source, v.bits)
		}
	}
}

func TestThePublishedKeyAgreementVectorsHold(t *testing.T) {
	if len(published) != 7 {
		t.Fatalf("want the 3 vectors of RFC 7027 and the 4 of RFC 6932, got %d", len(published))
	}
	agree(t, published)
}

func TestTheVectorsOfASeparateImplementationHoldForEverySize(t *testing.T) {
	if len(computed) != len(curves) {
		t.Fatalf("want one vector for each curve, got %d", len(computed))
	}
	agree(t, computed)
}

func TestTheArithmeticAgreesWithTheTextbookFormulas(t *testing.T) {
	for bits, get := range curves {
		curve := get()
		params := curve.Params()
		a := hex(t, rfc5639[bits][1])
		base := &point{params.Gx, params.Gy}
		for i := 0; i < 8; i++ {
			k, err := rand.Int(rand.Reader, params.N)
			if err != nil {
				t.Fatal(err)
			}
			l, _ := rand.Int(rand.Reader, params.N)
			if k.Sign() == 0 || l.Sign() == 0 {
				continue
			}
			wantK, wantL := referenceMult(k, base, a, params.P), referenceMult(l, base, a, params.P)
			xK, yK := curve.ScalarBaseMult(k.Bytes())
			xL, yL := curve.ScalarBaseMult(l.Bytes())
			if !same(xK, yK, wantK.x, wantK.y) || !same(xL, yL, wantL.x, wantL.y) {
				t.Fatalf("P%dr1: kG differs from the reference for k=%x", bits, k)
			}
			if sum := referenceAdd(wantK, wantL, a, params.P); sum != nil {
				if x, y := curve.Add(xK, yK, xL, yL); !same(x, y, sum.x, sum.y) {
					t.Errorf("P%dr1: Add differs from the reference", bits)
				}
				if x, y := curve.Add(xL, yL, xK, yK); !same(x, y, sum.x, sum.y) {
					t.Errorf("P%dr1: Add is not commutative", bits)
				}
			}
			double := referenceAdd(wantK, wantK, a, params.P)
			if x, y := curve.Double(xK, yK); !same(x, y, double.x, double.y) {
				t.Errorf("P%dr1: Double differs from the reference", bits)
			}
			if x, y := curve.Add(xK, yK, xK, yK); !same(x, y, double.x, double.y) {
				t.Errorf("P%dr1: adding a point to itself is not its double", bits)
			}
			product := referenceMult(l, wantK, a, params.P)
			if x, y := curve.ScalarMult(xK, yK, l.Bytes()); !same(x, y, product.x, product.y) {
				t.Errorf("P%dr1: ScalarMult differs from the reference", bits)
			}
			if !curve.IsOnCurve(xK, yK) {
				t.Errorf("P%dr1: a multiple of the base point is reported off the curve", bits)
			}
		}
	}
}

func TestThePointAtInfinityIsHandled(t *testing.T) {
	zero := new(big.Int)
	for bits, get := range curves {
		curve := get()
		params := curve.Params()
		negative := new(big.Int).Sub(params.P, params.Gy)
		if x, y := curve.Add(params.Gx, params.Gy, params.Gx, negative); !isInfinity(x, y) {
			t.Errorf("P%dr1: G + (-G) is not the point at infinity", bits)
		}
		if x, y := curve.Add(zero, zero, params.Gx, params.Gy); !same(x, y, params.Gx, params.Gy) {
			t.Errorf("P%dr1: infinity + G is not G", bits)
		}
		if x, y := curve.Add(params.Gx, params.Gy, zero, zero); !same(x, y, params.Gx, params.Gy) {
			t.Errorf("P%dr1: G + infinity is not G", bits)
		}
		if x, y := curve.Double(zero, zero); !isInfinity(x, y) {
			t.Errorf("P%dr1: the double of infinity is not infinity", bits)
		}
		if x, y := curve.ScalarBaseMult(nil); !isInfinity(x, y) {
			t.Errorf("P%dr1: 0 times G is not infinity", bits)
		}
		if x, y := curve.ScalarBaseMult([]byte{0, 0, 1}); !same(x, y, params.Gx, params.Gy) {
			t.Errorf("P%dr1: 1 times G, with leading zero bytes, is not G", bits)
		}
		if x, y := curve.ScalarMult(zero, zero, []byte{5}); !isInfinity(x, y) {
			t.Errorf("P%dr1: a multiple of infinity is not infinity", bits)
		}
	}
}

func TestPointsOffTheCurveAreRefused(t *testing.T) {
	for bits, get := range curves {
		curve := get()
		params := curve.Params()
		one := big.NewInt(1)
		cases := map[string][2]*big.Int{
			"the point at infinity":     {new(big.Int), new(big.Int)},
			"y changed":                 {params.Gx, new(big.Int).Add(params.Gy, one)},
			"x changed":                 {new(big.Int).Add(params.Gx, one), params.Gy},
			"x not reduced":             {new(big.Int).Add(params.Gx, params.P), params.Gy},
			"y not reduced":             {params.Gx, new(big.Int).Add(params.Gy, params.P)},
			"a negative coordinate":     {params.Gx, new(big.Int).Sub(params.Gy, params.P)},
			"the coordinates swapped":   {params.Gy, params.Gx},
			"a point of the NIST P-256": {elliptic.P256().Params().Gx, elliptic.P256().Params().Gy},
		}
		for name, c := range cases {
			if curve.IsOnCurve(c[0], c[1]) {
				t.Errorf("P%dr1: %s is reported on the curve", bits, name)
			}
		}
	}
}

func TestACurveIsOneValueAndCarriesNoName(t *testing.T) {
	for bits, get := range curves {
		if get() != get() {
			t.Errorf("P%dr1: two calls give two curves", bits)
		}
		// The gmrtd copy names a curve by its order when the name is empty.
		if name := get().Params().Name; name != "" {
			t.Errorf("P%dr1: unexpected name %q", bits, name)
		}
	}
}

func TestASignatureMadeOnACurveVerifiesOnItOnly(t *testing.T) {
	digest := sha256.Sum256([]byte("a document"))
	for bits, get := range curves {
		priv, err := ecdsa.GenerateKey(get(), rand.Reader)
		if err != nil {
			t.Fatalf("P%dr1: %v", bits, err)
		}
		r, s, err := ecdsa.Sign(rand.Reader, priv, digest[:])
		if err != nil {
			t.Fatalf("P%dr1: %v", bits, err)
		}
		if !ecdsa.Verify(&priv.PublicKey, digest[:], r, s) {
			t.Errorf("P%dr1: a signature does not verify with its own key", bits)
		}
		other := sha256.Sum256([]byte("another document"))
		if ecdsa.Verify(&priv.PublicKey, other[:], r, s) {
			t.Errorf("P%dr1: a signature verifies for other data", bits)
		}
	}
}
