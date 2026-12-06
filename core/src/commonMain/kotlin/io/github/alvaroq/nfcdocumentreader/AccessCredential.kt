package io.github.alvaroq.nfcdocumentreader

/**
 * What opens the chip: the key printed in the machine readable zone, or the
 * card access number printed on some ID cards.
 *
 * A credential is personal data. It is held in memory only and its
 * [toString] never prints the value.
 */
public sealed class AccessCredential {

    /**
     * The MRZ key: document number and the two dates as printed in the MRZ.
     *
     * @param documentNumber the full document number, 1 to 22 characters of
     * `A-Z`, `0-9` or `<` (a long TD1/TD2 number includes the part that
     * overflows into the optional data).
     * @param dateOfBirth `yyMMdd`.
     * @param dateOfExpiry `yyMMdd`.
     * @throws IllegalArgumentException when a field has an impossible shape.
     * The message never contains the value.
     */
    public class MrzKey(
        public val documentNumber: String,
        public val dateOfBirth: String,
        public val dateOfExpiry: String,
    ) : AccessCredential() {
        init {
            require(isDocumentNumber(documentNumber)) { "documentNumber must be 1-22 characters of A-Z, 0-9 or <" }
            require(isMrzDate(dateOfBirth)) { "dateOfBirth must be six digits (yyMMdd)" }
            require(isMrzDate(dateOfExpiry)) { "dateOfExpiry must be six digits (yyMMdd)" }
        }

        override fun equals(other: Any?): Boolean =
            other is MrzKey && documentNumber == other.documentNumber &&
                dateOfBirth == other.dateOfBirth && dateOfExpiry == other.dateOfExpiry

        override fun hashCode(): Int =
            (documentNumber.hashCode() * 31 + dateOfBirth.hashCode()) * 31 + dateOfExpiry.hashCode()

        override fun toString(): String = "MrzKey(redacted)"
    }

    /**
     * The card access number (CAN): six digits printed on the document. It
     * only works with PACE, so it is never tried with BAC.
     *
     * @throws IllegalArgumentException when [number] is not six digits. The
     * message never contains the value.
     */
    public class Can(public val number: String) : AccessCredential() {
        init {
            require(number.length == CAN_LENGTH && number.all { it in '0'..'9' }) { "A CAN is six digits" }
        }

        override fun equals(other: Any?): Boolean = other is Can && number == other.number
        override fun hashCode(): Int = number.hashCode()
        override fun toString(): String = "Can(redacted)"
    }

    internal companion object {
        const val CAN_LENGTH = 6
        const val MAX_DOCUMENT_NUMBER_LENGTH = 22

        fun isDocumentNumber(value: String): Boolean =
            value.length in 1..MAX_DOCUMENT_NUMBER_LENGTH &&
                value.all { it in 'A'..'Z' || it in '0'..'9' || it == '<' } &&
                value.any { it != '<' }

        fun isMrzDate(value: String): Boolean = value.length == 6 && value.all { it in '0'..'9' }
    }
}
