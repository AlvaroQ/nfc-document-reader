package facade

import (
	"archive/zip"
	"bytes"
	"encoding/asn1"
	"errors"
	"fmt"
	"io"
	"strings"
	"time"

	"github.com/gmrtd/gmrtd/cms"
)

// A CSCA master list (ICAO Doc 9303 part 12) is a CMS signed object whose
// content is a set of CSCA certificates. Nothing here reads a document.

var (
	oidMasterList        = asn1.ObjectIdentifier{2, 23, 136, 1, 1, 2}
	oidMasterListSigning = asn1.ObjectIdentifier{2, 23, 136, 1, 1, 3}
)

const (
	maxMasterListBytes = 32 * 1024 * 1024
	maxZipEntries      = 1000
)

// MasterList holds the certificates of a verified master list.
type MasterList struct {
	certificates [][]byte
}

// Count is the number of certificates, without duplicates.
func (m *MasterList) Count() int { return len(m.certificates) }

// Certificate returns one DER X.509 certificate, or nil outside 0..Count()-1.
func (m *MasterList) Certificate(index int) []byte {
	if index < 0 || index >= len(m.certificates) {
		return nil
	}
	return bytes.Clone(m.certificates[index])
}

// VerifyMasterList returns the certificates of masterList (the signed list,
// or a zip holding exactly one) when all of this holds at atEpochSeconds:
//   - the signed content is a master list of version 0;
//   - every signature of the object verifies with a certificate carried in it;
//   - that signer certificate has the master list signing key usage, is
//     inside its validity period and is not an authority;
//   - it was issued by one of issuers (DER X.509 certificates, one after
//     another), an authority inside its validity period with the signer's
//     issuer name and another key.
//
// The last rule ties the list to its publisher: without it anybody can sign
// a list. Any failure returns nil: never a part of a list.
//
// It returns no error on purpose: Kotlin/Native cannot import a bound
// function that returns both an object and an error.
//
// gmrtd asks more of the signer than the rules above: a digitalSignature key
// usage, and an authority key identifier matching the issuer's subject key
// identifier. The listed certificates are not judged: they are returned as
// published, expired ones and link certificates included.
func VerifyMasterList(masterList []byte, issuers []byte, atEpochSeconds int64) *MasterList {
	list, err := verifiedMasterList(masterList, issuers, atEpochSeconds)
	if err != nil {
		return nil
	}
	return list
}

// verifiedMasterList is VerifyMasterList with the rule that refused the list.
func verifiedMasterList(masterList []byte, issuers []byte, atEpochSeconds int64) (*MasterList, error) {
	certificates, err := verifyMasterList(masterList, issuers, time.Unix(atEpochSeconds, 0))
	if err != nil {
		return nil, err
	}
	return &MasterList{certificates}, nil
}

func verifyMasterList(input []byte, issuers []byte, at time.Time) ([][]byte, error) {
	if len(issuers) == 0 {
		return nil, errors.New("issuer: no issuer certificate was given")
	}
	pool := &cms.GenericCertPool{}
	if err := pool.Add(issuers); err != nil || pool.Count() == 0 {
		return nil, errors.New("issuer: a given issuer is not a certificate")
	}
	list, err := unzippedMasterList(input)
	if err != nil {
		return nil, err
	}
	signed, err := cms.ParseSignedData(list)
	if err != nil {
		return nil, errors.New("the input is not a signed object (CMS)")
	}
	if !signed.Content.EContentType.Equal(oidMasterList) {
		return nil, errors.New("wrong content type: the signed content is not a CSCA master list")
	}
	if len(signed.SignerInfos) == 0 {
		return nil, errors.New("signature: the list carries no signature")
	}
	// The signature of every signer, its certificate and the issuer of that certificate, at the given time.
	if _, err := signed.VerifyWithConfig(configAt(at), pool); err != nil {
		return nil, fmt.Errorf("signature, signer or issuer: %w", err)
	}
	signers, err := signed.SignerCertificates()
	if err != nil || len(signers) != len(signed.SignerInfos) {
		return nil, errors.New("signature: the signer certificate is not in the list object")
	}
	for i := range signers {
		if err := checkMasterListSigner(&signers[i], pool.All(), at); err != nil {
			return nil, err
		}
	}
	return listedCertificates(signed.Content.EContent)
}

// configAt is made for each call: verification writes into the configuration.
func configAt(at time.Time) *cms.CMSConfig {
	config := cms.NewDefaultCMSConfig()
	config.ReferenceTime = &at
	return config
}

func checkMasterListSigner(signer *cms.Certificate, issuers []cms.Certificate, at time.Time) error {
	usage, err := signer.TbsCertificate.Extensions.ExtKeyUsage()
	if err != nil || !usage.HasOID(oidMasterListSigning) {
		return errors.New("key usage: the signer certificate is not a master list signer")
	}
	// A signer that vouches for itself proves nothing: the issuer must be
	// another certificate, and a master list signer is never an authority.
	constraints, err := signer.TbsCertificate.Extensions.BasicConstraints()
	if err != nil || (constraints != nil && constraints.IsCA) {
		return errors.New("issuer: the signer certificate is an authority")
	}
	issuerName, err := signer.TbsCertificate.IssuerRDN()
	if err != nil {
		return errors.New("issuer: the signer certificate names no issuer")
	}
	named := &cms.GenericCertPool{}
	for i := range issuers {
		if bytes.Equal(issuers[i].Raw, signer.Raw) ||
			bytes.Equal(issuers[i].TbsCertificate.SubjectPublicKeyInfo.FullBytes, signer.TbsCertificate.SubjectPublicKeyInfo.FullBytes) {
			return errors.New("issuer: the signer certificate was given as its own issuer")
		}
		subject, err := issuers[i].TbsCertificate.SubjectRDN()
		if err == nil && subject.Equal(*issuerName) {
			named.AddCerts([]cms.Certificate{issuers[i]})
		}
	}
	// Among the issuers that carry the name the signer gives: an authority, valid at the time, whose key signed it.
	if named.Count() == 0 {
		return errors.New("issuer: the signer certificate was not issued by a given issuer certificate")
	}
	if _, err := signer.VerifyWithConfig(configAt(at), named); err != nil {
		return fmt.Errorf("issuer: the signer certificate was not issued by a given issuer certificate: %w", err)
	}
	return nil
}

func listedCertificates(content []byte) ([][]byte, error) {
	var list cms.CscaMasterList
	rest, err := asn1.Unmarshal(content, &list)
	if err != nil || len(rest) != 0 {
		return nil, errors.New("the master list content is malformed")
	}
	if list.Version != 0 {
		return nil, errors.New("version: only master lists of version 0 are known")
	}
	var certificates [][]byte
	seen := map[string]bool{}
	for i := range list.Certs {
		// Each entry must be exactly one certificate.
		parsed, err := cms.ParseCertificates(list.Certs[i].Cert)
		if err != nil || len(parsed) != 1 {
			return nil, errors.New("the master list content is malformed")
		}
		if der := string(list.Certs[i].Cert); !seen[der] {
			seen[der] = true
			certificates = append(certificates, bytes.Clone(list.Certs[i].Cert))
		}
	}
	if len(certificates) == 0 {
		return nil, errors.New("the master list holds no certificate")
	}
	return certificates, nil
}

// unzippedMasterList returns the single .ml entry when input is a zip, input itself otherwise.
func unzippedMasterList(input []byte) ([]byte, error) {
	if len(input) < 4 || input[0] != 'P' || input[1] != 'K' {
		return input, nil
	}
	archive, err := zip.NewReader(bytes.NewReader(input), int64(len(input)))
	if err != nil {
		return nil, errors.New("the zip cannot be read")
	}
	if len(archive.File) > maxZipEntries {
		return nil, errors.New("the zip holds too many entries")
	}
	var list *zip.File
	var declared uint64
	for _, file := range archive.File {
		if file.FileInfo().IsDir() {
			continue
		}
		// The sizes the archive declares are bounded as a whole, before anything is unpacked.
		declared += file.UncompressedSize64
		if declared > maxMasterListBytes {
			return nil, errors.New("the zip unpacks to too much data")
		}
		if strings.HasSuffix(strings.ToLower(file.Name), ".ml") {
			if list != nil {
				return nil, errors.New("the zip must hold exactly one .ml file, it holds more")
			}
			list = file
		}
	}
	if list == nil {
		return nil, errors.New("the zip must hold exactly one .ml file, it holds none")
	}
	entry, err := list.Open()
	if err != nil {
		return nil, errors.New("the zip cannot be read")
	}
	defer entry.Close()
	// Bounded again while unpacking: a declared size is only a claim.
	content, err := io.ReadAll(io.LimitReader(entry, maxMasterListBytes+1))
	if err != nil {
		return nil, errors.New("the zip cannot be read")
	}
	if len(content) > maxMasterListBytes {
		return nil, errors.New("the zip unpacks to too much data")
	}
	return content, nil
}
