package io.github.alvaroq.nfcdocumentreader.mrz

import io.github.alvaroq.nfcdocumentreader.AccessCredential

/*
 * ICAO 9303 parts 4 (TD3), 5 (TD1) and 6 (TD2). MRZ text is personal data:
 * nothing here logs or stores it.
 */

private const val TD1_LENGTH = 30
private const val TD2_LENGTH = 36
private const val TD3_LENGTH = 44

/** Letters OCR commonly returns for a digit. Applied only where a digit is required. */
private val DIGIT_LOOKALIKES: Map<Char, Char> = mapOf(
    'O' to '0', 'Q' to '0', 'D' to '0', 'U' to '0',
    'I' to '1', 'L' to '1', 'T' to '1',
    'Z' to '2', 'S' to '5', 'B' to '8', 'G' to '6',
)

/** Positions that hold a digit (dates, check digits), per line, for the OCR correction. */
private val TD3_LINE2_DIGITS: Set<Int> = (setOf(9, 42, 43) + (13..19) + (21..27))
private val TD2_LINE2_DIGITS: Set<Int> = (setOf(9, 35) + (13..19) + (21..27))
private val TD1_LINE1_DIGITS: Set<Int> = setOf(14)
private val TD1_LINE2_DIGITS: Set<Int> = (setOf(29) + (0..6) + (8..14))

/**
 * Decodes a complete MRZ: the two or three lines, with or without line
 * breaks (the content of DG1 has none). `null` when the text is not a TD1,
 * TD2 or TD3 zone. Wrong check digits do not reject it: see
 * [MrzData.checkDigitsValid].
 */
public fun parseMrz(text: String): MrzData? {
    val zone = text.filterNot { it == '\n' || it == '\r' || it == ' ' }
    if (!zone.all(::isMrzChar)) return null
    return when (zone.length) {
        TD1_LENGTH * 3 -> decodeTd1(zone.substring(0, 30), zone.substring(30, 60), zone.substring(60))
        TD2_LENGTH * 2 -> decodeTd2(zone.substring(0, 36), zone.substring(36))
        TD3_LENGTH * 2 -> decodeTd3(zone.substring(0, 44), zone.substring(44))
        else -> null
    }
}

/**
 * Finds the chip key in OCR [text] of a TD3, TD2 or TD1 zone. A key is
 * returned only when the check digits of the number, the date of birth, the
 * expiry and the composite one are all right, so a misread never reaches the
 * chip (wrong keys can lock it). `null` otherwise.
 */
public fun accessKeyFromMrzText(text: String): AccessCredential.MrzKey? {
    val rawLines = text.lines().map(::normalizeMrzLine).filter { it.isNotEmpty() }
    // OCR sometimes splits one MRZ line in two: the whole text as one line is a candidate too.
    val lines = rawLines + normalizeMrzLine(text)

    for (line in lines) {
        if (line.length < TD3_LENGTH) continue
        for (window in windows(line, TD3_LENGTH)) {
            val fixed = fixDigits(window, TD3_LINE2_DIGITS) ?: continue
            decodeTd3(null, fixed).validKey()?.let { return it }
        }
    }
    for (line in rawLines) {
        if (line.length !in TD2_LENGTH until TD3_LENGTH) continue
        for (window in windows(line, TD2_LENGTH)) {
            val fixed = fixDigits(window, TD2_LINE2_DIGITS) ?: continue
            decodeTd2(null, fixed).validKey()?.let { return it }
        }
    }
    for ((first, second) in rawLines.zipWithNext()) {
        if (first.length !in TD1_LENGTH until TD2_LENGTH || second.length !in TD1_LENGTH until TD2_LENGTH) continue
        for (window1 in windows(first, TD1_LENGTH)) {
            val line1 = fixDigits(window1, TD1_LINE1_DIGITS) ?: continue
            for (window2 in windows(second, TD1_LENGTH)) {
                val line2 = fixDigits(window2, TD1_LINE2_DIGITS) ?: continue
                decodeTd1(line1, line2, null).validKey()?.let { return it }
            }
        }
    }
    return null
}

/**
 * A key typed by a person: an alphanumeric document number and both dates as
 * real `dd/MM/yyyy` (or `ddMMyyyy`) dates. `null` when any is not valid.
 */
public fun typedAccessKey(number: String, birthDate: String, expiryDate: String): AccessCredential.MrzKey? {
    val cleanNumber = number.filterNot(Char::isWhitespace).uppercase()
        .takeIf { it.length in 1..AccessCredential.MAX_DOCUMENT_NUMBER_LENGTH && it.all(::isMrzAlphanumeric) }
        ?: return null
    return AccessCredential.MrzKey(
        documentNumber = cleanNumber,
        dateOfBirth = birthDate.withDateSlashes().toYyMmDd() ?: return null,
        dateOfExpiry = expiryDate.withDateSlashes().toYyMmDd() ?: return null,
    )
}

/**
 * Camera frames are noisy: a key is accepted only when two frames in a row
 * give the same valid key, on top of the check digits. Holds the last key in
 * memory only.
 */
public class MrzScanConfirmation {
    private var last: AccessCredential.MrzKey? = null

    /** Feeds one frame's OCR text; returns the key once two frames in a row agree. */
    public fun offer(text: String): AccessCredential.MrzKey? {
        val key = accessKeyFromMrzText(text)
        val confirmed = key != null && key == last
        last = key
        return if (confirmed) key else null
    }
}

/** ICAO 9303 check digit: weights 7-3-1, `<` = 0, `A`..`Z` = 10..35. */
internal fun checkDigit(field: String): Char {
    val weights = intArrayOf(7, 3, 1)
    val sum = field.foldIndexed(0) { index, acc, c ->
        val value = when (c) {
            in '0'..'9' -> c - '0'
            in 'A'..'Z' -> c - 'A' + 10
            else -> 0
        }
        acc + value * weights[index % 3]
    }
    return '0' + sum % 10
}

private fun MrzData?.validKey(): AccessCredential.MrzKey? = this?.takeIf { it.checkDigitsValid }?.accessKey()

private fun windows(line: String, length: Int): Sequence<String> =
    (0..line.length - length).asSequence().map { line.substring(it, it + length) }

/** Replaces digit lookalikes at [digitPositions]; `null` when the line holds a character no MRZ has. */
private fun fixDigits(line: String, digitPositions: Set<Int>): String? {
    val fixed = CharArray(line.length) { i ->
        val c = line[i]
        if (i in digitPositions) DIGIT_LOOKALIKES[c] ?: c else c
    }.concatToString()
    return fixed.takeIf { it.all(::isMrzChar) }
}

private fun normalizeMrzLine(raw: String): String =
    raw.uppercase().filterNot(Char::isWhitespace).replace('«', '<')

private fun isMrzAlphanumeric(c: Char): Boolean = c in 'A'..'Z' || c in '0'..'9'
private fun isMrzChar(c: Char): Boolean = isMrzAlphanumeric(c) || c == '<'
private fun String.isDigits(): Boolean = all { it in '0'..'9' }

/** The number of a TD1/TD2 document and whether its check digit is right. */
private class DocumentNumber(val value: String, val valid: Boolean, val optionalData: String)

/**
 * ICAO 9303 part 5 §4.2.2.2 / part 6: a number longer than nine characters
 * puts `<` in the check digit position and continues in the optional data,
 * followed by its check digit and a filler.
 */
private fun documentNumber(field: String, check: Char, optional: String, allowLong: Boolean): DocumentNumber {
    if (allowLong && check == '<') {
        val rest = optional.trimEnd('<')
        if (rest.length >= 2 && '<' !in rest) {
            val number = field + rest.dropLast(1)
            return DocumentNumber(number, checkDigit(number) == rest.last(), optionalData = "")
        }
    }
    return DocumentNumber(field.trimEnd('<'), checkDigit(field) == check, optional.trimEnd('<'))
}

private fun names(field: String?): Pair<String, String> {
    if (field == null) return "" to ""
    val surname = field.substringBefore("<<").replace('<', ' ').trim()
    val given = field.substringAfter("<<", "").replace('<', ' ').trim()
    return surname to given
}

private fun sex(c: Char): String = when (c) {
    'M' -> "M"
    'F' -> "F"
    else -> "X"
}

private fun decodeTd3(line1: String?, line2: String): MrzData? {
    if (line2.length != TD3_LENGTH || (line1 != null && line1.length != TD3_LENGTH)) return null
    val number = documentNumber(line2.substring(0, 9), line2[9], line2.substring(28, 42), allowLong = false)
    val birth = line2.substring(13, 19)
    val expiry = line2.substring(21, 27)
    val composite = line2.substring(0, 10) + line2.substring(13, 20) + line2.substring(21, 43)
    val (surname, given) = names(line1?.substring(5))
    return MrzData(
        format = MrzFormat.TD3,
        documentCode = line1?.substring(0, 2)?.trimEnd('<').orEmpty(),
        issuingState = line1?.substring(2, 5)?.trimEnd('<').orEmpty(),
        documentNumber = number.value,
        surname = surname,
        givenNames = given,
        nationality = line2.substring(10, 13).trimEnd('<'),
        dateOfBirth = birth,
        dateOfExpiry = expiry,
        sex = sex(line2[20]),
        optionalData = number.optionalData,
        checkDigitsValid = number.valid && birth.isDigits() && expiry.isDigits() &&
            checkDigit(birth) == line2[19] && checkDigit(expiry) == line2[27] && checkDigit(composite) == line2[43],
    )
}

private fun decodeTd2(line1: String?, line2: String): MrzData? {
    if (line2.length != TD2_LENGTH || (line1 != null && line1.length != TD2_LENGTH)) return null
    val number = documentNumber(line2.substring(0, 9), line2[9], line2.substring(28, 35), allowLong = true)
    val birth = line2.substring(13, 19)
    val expiry = line2.substring(21, 27)
    val composite = line2.substring(0, 10) + line2.substring(13, 20) + line2.substring(21, 35)
    val (surname, given) = names(line1?.substring(5))
    return MrzData(
        format = MrzFormat.TD2,
        documentCode = line1?.substring(0, 2)?.trimEnd('<').orEmpty(),
        issuingState = line1?.substring(2, 5)?.trimEnd('<').orEmpty(),
        documentNumber = number.value,
        surname = surname,
        givenNames = given,
        nationality = line2.substring(10, 13).trimEnd('<'),
        dateOfBirth = birth,
        dateOfExpiry = expiry,
        sex = sex(line2[20]),
        optionalData = number.optionalData,
        checkDigitsValid = number.valid && birth.isDigits() && expiry.isDigits() &&
            checkDigit(birth) == line2[19] && checkDigit(expiry) == line2[27] && checkDigit(composite) == line2[35],
    )
}

private fun decodeTd1(line1: String, line2: String, line3: String?): MrzData? {
    if (line1.length != TD1_LENGTH || line2.length != TD1_LENGTH || (line3 != null && line3.length != TD1_LENGTH)) return null
    val number = documentNumber(line1.substring(5, 14), line1[14], line1.substring(15, 30), allowLong = true)
    val birth = line2.substring(0, 6)
    val expiry = line2.substring(8, 14)
    val composite = line1.substring(5, 30) + line2.substring(0, 7) + line2.substring(8, 15) + line2.substring(18, 29)
    val (surname, given) = names(line3)
    return MrzData(
        format = MrzFormat.TD1,
        documentCode = line1.substring(0, 2).trimEnd('<'),
        issuingState = line1.substring(2, 5).trimEnd('<'),
        documentNumber = number.value,
        surname = surname,
        givenNames = given,
        nationality = line2.substring(15, 18).trimEnd('<'),
        dateOfBirth = birth,
        dateOfExpiry = expiry,
        sex = sex(line2[7]),
        optionalData = listOf(number.optionalData, line2.substring(18, 29).trimEnd('<')).filter { it.isNotEmpty() }.joinToString(" "),
        checkDigitsValid = number.valid && birth.isDigits() && expiry.isDigits() &&
            checkDigit(birth) == line2[6] && checkDigit(expiry) == line2[14] && checkDigit(composite) == line2[29],
    )
}

/** `ddMMyyyy` -> `dd/MM/yyyy`; anything else unchanged. */
private fun String.withDateSlashes(): String {
    val digits = trim()
    return if (digits.length == 8 && digits.isDigits()) {
        "${digits.substring(0, 2)}/${digits.substring(2, 4)}/${digits.substring(4)}"
    } else {
        digits
    }
}

/** A real `dd/MM/yyyy` date as `yyMMdd`, or `null`. */
private fun String.toYyMmDd(): String? {
    val parts = split('/')
    if (parts.size != 3 || parts[0].length != 2 || parts[1].length != 2 || parts[2].length != 4) return null
    if (!parts.all { it.isDigits() }) return null
    val day = parts[0].toInt()
    val month = parts[1].toInt()
    val year = parts[2].toInt()
    if (month !in 1..12 || day < 1) return null
    val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    val daysInMonth = when (month) {
        2 -> if (leap) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
    if (day > daysInMonth) return null
    return parts[2].substring(2) + parts[1] + parts[0]
}
