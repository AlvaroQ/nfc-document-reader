// Package brainpool offers the seven "r1" elliptic curves of RFC 5639 as
// elliptic.Curve values.
//
// It is written from RFC 5639 (the domain parameters, in parameters.go) and
// the textbook formulas for curves in short Weierstrass form with any
// coefficient a; the curve methods of crypto/elliptic assume a = -3 and
// cannot be used. The arithmetic runs on math/big and is NOT constant time:
// the time of a multiplication depends on the scalar. It is meant for
// verifying signatures and for the key agreements of a document read, whose
// keys last one session, not for long-term private keys.
package brainpool

import (
	"crypto/elliptic"
	"math/big"
	"sync"
)

// curve is y² = x³ + ax + b over the prime field of params.P.
type curve struct {
	params *elliptic.CurveParams
	a      *big.Int
}

var (
	once   sync.Once
	byBits map[int]*curve
)

func get(bits int) elliptic.Curve {
	once.Do(func() {
		byBits = make(map[int]*curve, len(rfc5639))
		for size, text := range rfc5639 {
			var values [6]*big.Int
			for i := range text {
				value, ok := new(big.Int).SetString(text[i], 16)
				if !ok {
					panic("brainpool: a parameter is not a number")
				}
				values[i] = value
			}
			// Name stays empty: these curves are told apart by their parameters.
			byBits[size] = &curve{
				params: &elliptic.CurveParams{P: values[0], B: values[2], Gx: values[3], Gy: values[4], N: values[5], BitSize: size},
				a:      values[1],
			}
		}
	})
	return byBits[bits]
}

// P160r1 returns brainpoolP160r1. Every call returns the same value.
func P160r1() elliptic.Curve { return get(160) }

// P192r1 returns brainpoolP192r1.
func P192r1() elliptic.Curve { return get(192) }

// P224r1 returns brainpoolP224r1.
func P224r1() elliptic.Curve { return get(224) }

// P256r1 returns brainpoolP256r1.
func P256r1() elliptic.Curve { return get(256) }

// P320r1 returns brainpoolP320r1.
func P320r1() elliptic.Curve { return get(320) }

// P384r1 returns brainpoolP384r1.
func P384r1() elliptic.Curve { return get(384) }

// P512r1 returns brainpoolP512r1.
func P512r1() elliptic.Curve { return get(512) }

// Params returns the parameters crypto/elliptic knows about. The coefficient
// a is not among them: do not call the methods of the returned value, which
// assume a = -3.
func (c *curve) Params() *elliptic.CurveParams { return c.params }

// IsOnCurve reports whether (x, y) is a point of the curve with both
// coordinates in [0, p). The point at infinity, (0, 0), is not.
func (c *curve) IsOnCurve(x, y *big.Int) bool {
	p := c.params.P
	if x == nil || y == nil || x.Sign() < 0 || y.Sign() < 0 || x.Cmp(p) >= 0 || y.Cmp(p) >= 0 {
		return false
	}
	left := new(big.Int).Mul(y, y)
	right := new(big.Int).Mul(x, x)
	right.Add(right, c.a).Mul(right, x).Add(right, c.params.B)
	return left.Sub(left, right).Mod(left, p).Sign() == 0
}

// jacobian is the point (X/Z², Y/Z³); Z = 0 is the point at infinity.
type jacobian struct{ x, y, z *big.Int }

func infinity() *jacobian { return &jacobian{new(big.Int), big.NewInt(1), new(big.Int)} }

// lift takes an affine point; (0, 0) stands for the point at infinity, as in crypto/elliptic.
func lift(x, y *big.Int) *jacobian {
	if x.Sign() == 0 && y.Sign() == 0 {
		return infinity()
	}
	return &jacobian{new(big.Int).Set(x), new(big.Int).Set(y), big.NewInt(1)}
}

func (c *curve) affine(point *jacobian) (x, y *big.Int) {
	if point.z.Sign() == 0 {
		return new(big.Int), new(big.Int)
	}
	p := c.params.P
	inverse := new(big.Int).ModInverse(point.z, p)
	square := new(big.Int).Mul(inverse, inverse)
	square.Mod(square, p)
	x = new(big.Int).Mul(point.x, square)
	x.Mod(x, p)
	y = new(big.Int).Mul(point.y, square)
	y.Mul(y, inverse).Mod(y, p)
	return x, y
}

// double returns 2·point: with S = 4XY² and M = 3X² + aZ⁴,
// X' = M² − 2S, Y' = M(S − X') − 8Y⁴, Z' = 2YZ.
func (c *curve) double(point *jacobian) *jacobian {
	p := c.params.P
	if point.z.Sign() == 0 || point.y.Sign() == 0 {
		return infinity()
	}
	ySquare := new(big.Int).Mul(point.y, point.y)
	ySquare.Mod(ySquare, p)
	s := new(big.Int).Mul(point.x, ySquare)
	s.Lsh(s, 2).Mod(s, p)
	zSquare := new(big.Int).Mul(point.z, point.z)
	zSquare.Mod(zSquare, p)
	m := new(big.Int).Mul(zSquare, zSquare)
	m.Mod(m, p).Mul(m, c.a)
	xSquare := new(big.Int).Mul(point.x, point.x)
	m.Add(m, xSquare).Add(m, xSquare).Add(m, xSquare).Mod(m, p)

	x := new(big.Int).Mul(m, m)
	x.Sub(x, s).Sub(x, s).Mod(x, p)
	y := new(big.Int).Sub(s, x)
	y.Mul(y, m)
	yFourth := new(big.Int).Mul(ySquare, ySquare)
	y.Sub(y, yFourth.Lsh(yFourth, 3)).Mod(y, p)
	z := new(big.Int).Mul(point.y, point.z)
	z.Lsh(z, 1).Mod(z, p)
	return &jacobian{x, y, z}
}

// add returns first + second: with U1 = X1Z2², U2 = X2Z1², S1 = Y1Z2³,
// S2 = Y2Z1³, H = U2 − U1 and R = S2 − S1,
// X3 = R² − H³ − 2U1H², Y3 = R(U1H² − X3) − S1H³, Z3 = HZ1Z2.
func (c *curve) add(first, second *jacobian) *jacobian {
	p := c.params.P
	if first.z.Sign() == 0 {
		return second
	}
	if second.z.Sign() == 0 {
		return first
	}
	z1Square := new(big.Int).Mul(first.z, first.z)
	z1Square.Mod(z1Square, p)
	z2Square := new(big.Int).Mul(second.z, second.z)
	z2Square.Mod(z2Square, p)
	u1 := new(big.Int).Mul(first.x, z2Square)
	u1.Mod(u1, p)
	u2 := new(big.Int).Mul(second.x, z1Square)
	u2.Mod(u2, p)
	s1 := new(big.Int).Mul(first.y, z2Square)
	s1.Mul(s1, second.z).Mod(s1, p)
	s2 := new(big.Int).Mul(second.y, z1Square)
	s2.Mul(s2, first.z).Mod(s2, p)

	h := new(big.Int).Sub(u2, u1)
	h.Mod(h, p)
	r := new(big.Int).Sub(s2, s1)
	r.Mod(r, p)
	if h.Sign() == 0 {
		if r.Sign() != 0 {
			// The same x and opposite y.
			return infinity()
		}
		return c.double(first)
	}
	hSquare := new(big.Int).Mul(h, h)
	hSquare.Mod(hSquare, p)
	hCube := new(big.Int).Mul(hSquare, h)
	hCube.Mod(hCube, p)
	u1hSquare := new(big.Int).Mul(u1, hSquare)
	u1hSquare.Mod(u1hSquare, p)

	x := new(big.Int).Mul(r, r)
	x.Sub(x, hCube).Sub(x, u1hSquare).Sub(x, u1hSquare).Mod(x, p)
	y := new(big.Int).Sub(u1hSquare, x)
	y.Mul(y, r)
	y.Sub(y, s1.Mul(s1, hCube)).Mod(y, p)
	z := new(big.Int).Mul(first.z, second.z)
	z.Mul(z, h).Mod(z, p)
	return &jacobian{x, y, z}
}

// Add returns the sum of two points of the curve. (0, 0) is the point at infinity.
func (c *curve) Add(x1, y1, x2, y2 *big.Int) (x, y *big.Int) {
	return c.affine(c.add(lift(x1, y1), lift(x2, y2)))
}

// Double returns twice a point of the curve.
func (c *curve) Double(x1, y1 *big.Int) (x, y *big.Int) {
	return c.affine(c.double(lift(x1, y1)))
}

// ScalarMult returns k times a point of the curve, k a big-endian number of
// any length. A point that is not on the curve (IsOnCurve) gives the point
// at infinity, (0, 0): the ECDSA verification of the standard library does
// not check the public key of a curve of its own, and takes that answer as
// a signature that does not hold.
func (c *curve) ScalarMult(x1, y1 *big.Int, k []byte) (x, y *big.Int) {
	if !c.IsOnCurve(x1, y1) {
		return new(big.Int), new(big.Int)
	}
	point := lift(x1, y1)
	result := infinity()
	for _, octet := range k {
		for bit := 7; bit >= 0; bit-- {
			result = c.double(result)
			if octet>>uint(bit)&1 == 1 {
				result = c.add(result, point)
			}
		}
	}
	return c.affine(result)
}

// ScalarBaseMult returns k times the base point.
func (c *curve) ScalarBaseMult(k []byte) (x, y *big.Int) {
	return c.ScalarMult(c.params.Gx, c.params.Gy, k)
}
