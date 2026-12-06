package facade

import (
	"encoding/asn1"
	"fmt"
	"math/big"
	"regexp"
	"strings"
)

// Why the chip-authenticity step failed, for the opt-in diagnostics of the
// host. It never carries the text of an error: gmrtd error texts can hold
// chip key bytes, answers of the chip and session MACs. Only three kinds of
// facts leave this file:
//   - the fixed stage names gmrtd writes in square brackets, phrases from the
//     closed list below, and four-digit status words;
//   - the object identifiers announced in EF.DG14, with the small integers
//     next to them (version, key identifier);
//   - for a key, how its curve is given (named, or explicit with the size
//     and the first four bytes of the field prime, a public constant).
//
// No key, no answer of the chip and nothing of the holder is included.

var (
	stageMark  = regexp.MustCompile(`\[[A-Za-z0-9_.:\- ]{1,48}\]`)
	statusMark = regexp.MustCompile(`(?i)status:?\s*(?:0x)?([0-9a-f]{4})\b`)
)

// Fixed phrases of gmrtd v1.10.0 (chipauth, cms, iso7816) worth telling apart.
var failurePhrases = []string{
	"DH not currently supported",
	"unsupported public key type",
	"Unsupported EC Named Curve",
	"unsupported CA EC",
	"unable to locate public key",
	"Unable to resolve",
	"missing 7C tag",
	"unable to select DG14",
	"missing data",
	"MSE:Set AT failed",
	"MSE:Set KAT failed",
	"bad rApdu status",
	"extended Le rejected",
	"MAC",
}

func failureShape(err error) string {
	if err == nil {
		return "none"
	}
	text := err.Error()
	parts := stageMark.FindAllString(text, 8)
	lower := strings.ToLower(text)
	for _, phrase := range failurePhrases {
		if strings.Contains(lower, strings.ToLower(phrase)) {
			parts = append(parts, "'"+phrase+"'")
		}
	}
	for _, m := range statusMark.FindAllStringSubmatch(text, 4) {
		parts = append(parts, "sw="+strings.ToUpper(m[1]))
	}
	if len(parts) == 0 {
		return "unrecognised"
	}
	return strings.Join(parts, " ")
}

// securityInfos lists what EF.DG14 announces, without any key material.
func securityInfos(dg14 []byte) string {
	if len(dg14) == 0 {
		return "absent"
	}
	var file, set asn1.RawValue
	if _, err := asn1.Unmarshal(dg14, &file); err != nil {
		return "unparsed"
	}
	if _, err := asn1.Unmarshal(file.Bytes, &set); err != nil {
		return "unparsed"
	}
	var out []string
	rest := set.Bytes
	for len(rest) > 0 && len(out) < 16 {
		var info asn1.RawValue
		var err error
		if rest, err = asn1.Unmarshal(rest, &info); err != nil {
			return strings.Join(append(out, "unparsed"), "; ")
		}
		out = append(out, securityInfo(info.Bytes))
	}
	return strings.Join(out, "; ")
}

func securityInfo(body []byte) string {
	var id asn1.ObjectIdentifier
	rest, err := asn1.Unmarshal(body, &id)
	if err != nil {
		return "unparsed"
	}
	parts := []string{id.String()}
	for len(rest) > 0 && len(parts) < 6 {
		var el asn1.RawValue
		if rest, err = asn1.Unmarshal(rest, &el); err != nil {
			return strings.Join(append(parts, "unparsed"), " ")
		}
		switch {
		case el.Class == asn1.ClassUniversal && el.Tag == asn1.TagInteger && len(el.Bytes) <= 4:
			parts = append(parts, "int="+new(big.Int).SetBytes(el.Bytes).String())
		case el.Class == asn1.ClassUniversal && el.Tag == asn1.TagSequence:
			parts = append(parts, "key{"+keyShape(el.Bytes)+"}")
		default:
			parts = append(parts, fmt.Sprintf("tag%d(%dB)", el.Tag, len(el.Bytes)))
		}
	}
	return strings.Join(parts, " ")
}

// keyShape describes a SubjectPublicKeyInfo or an AlgorithmIdentifier: the
// algorithm and how the curve is given, never the key.
func keyShape(body []byte) string {
	var first asn1.RawValue
	if _, err := asn1.Unmarshal(body, &first); err != nil {
		return "unparsed"
	}
	algorithm := body
	if first.Class == asn1.ClassUniversal && first.Tag == asn1.TagSequence {
		algorithm = first.Bytes
	}
	var id asn1.ObjectIdentifier
	rest, err := asn1.Unmarshal(algorithm, &id)
	if err != nil {
		return "unparsed"
	}
	if len(rest) == 0 {
		return id.String() + " no-params"
	}
	var params asn1.RawValue
	if _, err := asn1.Unmarshal(rest, &params); err != nil {
		return id.String() + " params-unparsed"
	}
	switch {
	case params.Class == asn1.ClassUniversal && params.Tag == asn1.TagOID:
		var curve asn1.ObjectIdentifier
		if _, err := asn1.Unmarshal(params.FullBytes, &curve); err != nil {
			return id.String() + " named-unparsed"
		}
		return id.String() + " named=" + curve.String()
	case params.Class == asn1.ClassUniversal && params.Tag == asn1.TagSequence:
		return id.String() + " explicit " + explicitField(params.Bytes)
	default:
		return fmt.Sprintf("%s params-tag%d", id.String(), params.Tag)
	}
}

// explicitField reads ECParameters as far as the field: version, then
// FieldID { fieldType, prime }.
func explicitField(body []byte) string {
	var version, field asn1.RawValue
	rest, err := asn1.Unmarshal(body, &version)
	if err != nil {
		return "unparsed"
	}
	if _, err := asn1.Unmarshal(rest, &field); err != nil {
		return "unparsed"
	}
	var fieldType asn1.ObjectIdentifier
	rest, err = asn1.Unmarshal(field.Bytes, &fieldType)
	if err != nil {
		return "unparsed"
	}
	var prime asn1.RawValue
	if _, err := asn1.Unmarshal(rest, &prime); err != nil || prime.Tag != asn1.TagInteger {
		return "field=" + fieldType.String()
	}
	p := new(big.Int).SetBytes(prime.Bytes)
	head := p.Bytes()
	if len(head) > 4 {
		head = head[:4]
	}
	return fmt.Sprintf("field=%s p=%dbit %X..", fieldType.String(), p.BitLen(), head)
}
