package io.github.alvaroq.nfcdocumentreader

/**
 * Verifies a CSCA master list (ICAO Doc 9303 part 12) and returns its
 * certificates. The core holds no implementation and no certificate: an
 * engine or an optional artifact provides one.
 *
 * An implementation accepts a list only when every signature of the signed
 * object verifies with a certificate carried in it, that signer certificate
 * is a master list signer inside its validity period at [verify]'s time, and
 * it was issued by one of the given issuer certificates (the CSCA of the
 * publishing State, obtained by the application through another channel).
 */
public fun interface MasterListVerifier {
    /**
     * @param masterList the bytes as published: the signed list, or a zip
     * archive holding exactly one list.
     * @param issuerCertificates DER X.509 certificates the signer of the list
     * must be issued by.
     * @return the DER X.509 certificates of the list, or null when the list
     * is refused for any reason. Never a partial list.
     */
    public fun verify(masterList: ByteArray, issuerCertificates: List<ByteArray>, atEpochSeconds: Long): List<ByteArray>?
}
