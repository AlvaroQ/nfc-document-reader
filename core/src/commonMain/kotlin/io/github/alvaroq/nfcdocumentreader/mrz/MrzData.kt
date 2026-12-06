package io.github.alvaroq.nfcdocumentreader.mrz

import io.github.alvaroq.nfcdocumentreader.AccessCredential

/** ICAO 9303 machine readable zone sizes: TD1 3x30 (cards), TD2 2x36, TD3 2x44 (passports). */
public enum class MrzFormat { TD1, TD2, TD3 }

/**
 * A decoded machine readable zone. Personal data: held in memory only, and
 * [toString] prints none of it.
 */
public class MrzData(
    public val format: MrzFormat,
    public val documentCode: String,
    public val issuingState: String,
    /** The full number: a long TD1/TD2 number includes the part stored in the optional data. */
    public val documentNumber: String,
    public val surname: String,
    public val givenNames: String,
    public val nationality: String,
    /** `yyMMdd`. */
    public val dateOfBirth: String,
    /** `yyMMdd`. */
    public val dateOfExpiry: String,
    /** `M`, `F` or `X`. */
    public val sex: String,
    public val optionalData: String,
    /** Whether the check digits of the number, both dates and the composite one are right. */
    public val checkDigitsValid: Boolean,
) {
    /** The key that opens the chip of this document, or `null` when a field has an impossible shape. */
    public fun accessKey(): AccessCredential.MrzKey? =
        if (AccessCredential.isDocumentNumber(documentNumber) &&
            AccessCredential.isMrzDate(dateOfBirth) && AccessCredential.isMrzDate(dateOfExpiry)
        ) {
            AccessCredential.MrzKey(documentNumber, dateOfBirth, dateOfExpiry)
        } else {
            null
        }

    override fun toString(): String = "MrzData(format=$format, redacted)"
}
