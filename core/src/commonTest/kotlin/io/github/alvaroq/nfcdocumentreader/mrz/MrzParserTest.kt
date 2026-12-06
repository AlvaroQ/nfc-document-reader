package io.github.alvaroq.nfcdocumentreader.mrz

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Every zone here is the ICAO 9303 specimen (state "UTO", Anna Maria Eriksson) or built from it.
private const val TD3_1 = "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<"
private const val TD3_2 = "L898902C36UTO7408122F1204159ZE184226B<<<<<10"
private const val TD2_1 = "I<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<"
private const val TD2_2 = "D231458907UTO7408122F1204159<<<<<<<6"
private const val TD1_1 = "I<UTOD231458907<<<<<<<<<<<<<<<"
private const val TD1_2 = "7408122F1204159UTO<<<<<<<<<<<6"
private const val TD1_3 = "ERIKSSON<<ANNA<MARIA<<<<<<<<<<"

private val TD3_KEY = AccessCredential.MrzKey("L898902C3", "740812", "120415")
private val CARD_KEY = AccessCredential.MrzKey("D23145890", "740812", "120415")

/** A TD1 zone whose document number has twelve characters (ICAO 9303 part 5 §4.2.2.2). */
private fun longTd1(): Pair<String, String> {
    val number = "D23145890734"
    val line1 = ("I<UTO" + number.take(9) + "<" + number.drop(9) + checkDigit(number)).padEnd(30, '<')
    val body = "7408122F1204159UTO<<<<<<<<<<<"
    val composite = line1.substring(5) + body.substring(0, 7) + body.substring(8, 15) + body.substring(18, 29)
    return line1 to body + checkDigit(composite)
}

/** A TD2 zone whose document number has twelve characters (ICAO 9303 part 6). */
private fun longTd2(): String {
    val number = "D23145890734"
    val body = number.take(9) + "<" + "UTO" + "7408122F1204159" + (number.drop(9) + checkDigit(number)).padEnd(7, '<')
    val composite = body.substring(0, 10) + body.substring(13, 20) + body.substring(21, 35)
    return body + checkDigit(composite)
}

class MrzParserTest {
    @Test
    fun check_digit_follows_icao_weights() {
        assertEquals('6', checkDigit("L898902C3"))
        assertEquals('2', checkDigit("740812"))
        assertEquals('9', checkDigit("120415"))
        assertEquals('7', checkDigit("D23145890"))
        assertEquals('0', checkDigit("<<<<<<"))
    }

    @Test
    fun parses_a_td3_zone() {
        val mrz = assertNotNull(parseMrz(TD3_1 + "\n" + TD3_2))
        assertEquals(MrzFormat.TD3, mrz.format)
        assertEquals("P", mrz.documentCode)
        assertEquals("UTO", mrz.issuingState)
        assertEquals("L898902C3", mrz.documentNumber)
        assertEquals("ERIKSSON", mrz.surname)
        assertEquals("ANNA MARIA", mrz.givenNames)
        assertEquals("UTO", mrz.nationality)
        assertEquals("740812", mrz.dateOfBirth)
        assertEquals("120415", mrz.dateOfExpiry)
        assertEquals("F", mrz.sex)
        assertEquals("ZE184226B", mrz.optionalData)
        assertTrue(mrz.checkDigitsValid)
        assertEquals(TD3_KEY, mrz.accessKey())
    }

    @Test
    fun parses_the_zone_without_line_breaks_as_dg1_stores_it() {
        assertEquals(TD3_KEY, parseMrz(TD3_1 + TD3_2)?.accessKey())
        assertEquals(CARD_KEY, parseMrz(TD1_1 + TD1_2 + TD1_3)?.accessKey())
    }

    @Test
    fun parses_a_td2_zone() {
        val mrz = assertNotNull(parseMrz(TD2_1 + "\n" + TD2_2))
        assertEquals(MrzFormat.TD2, mrz.format)
        assertEquals("I", mrz.documentCode)
        assertEquals("D23145890", mrz.documentNumber)
        assertEquals("ERIKSSON", mrz.surname)
        assertEquals("ANNA MARIA", mrz.givenNames)
        assertEquals("", mrz.optionalData)
        assertTrue(mrz.checkDigitsValid)
    }

    @Test
    fun parses_a_td1_zone() {
        val mrz = assertNotNull(parseMrz(listOf(TD1_1, TD1_2, TD1_3).joinToString("\r\n")))
        assertEquals(MrzFormat.TD1, mrz.format)
        assertEquals("UTO", mrz.issuingState)
        assertEquals("D23145890", mrz.documentNumber)
        assertEquals("ERIKSSON", mrz.surname)
        assertEquals("ANNA MARIA", mrz.givenNames)
        assertEquals("UTO", mrz.nationality)
        assertEquals("F", mrz.sex)
        assertTrue(mrz.checkDigitsValid)
        assertEquals(CARD_KEY, mrz.accessKey())
    }

    @Test
    fun a_long_document_number_continues_in_the_optional_data() {
        val (line1, line2) = longTd1()
        val td1 = assertNotNull(parseMrz(line1 + line2 + TD1_3))
        assertEquals("D23145890734", td1.documentNumber)
        assertEquals("", td1.optionalData)
        assertTrue(td1.checkDigitsValid)

        val td2 = assertNotNull(parseMrz(TD2_1 + longTd2()))
        assertEquals("D23145890734", td2.documentNumber)
        assertTrue(td2.checkDigitsValid)
        assertEquals(AccessCredential.MrzKey("D23145890734", "740812", "120415"), td2.accessKey())
    }

    @Test
    fun wrong_check_digits_are_reported_not_hidden() {
        val wrongNumber = assertNotNull(parseMrz(TD3_1 + TD3_2.replaceRange(9, 10, "7")))
        assertFalse(wrongNumber.checkDigitsValid)
        val wrongComposite = assertNotNull(parseMrz(TD3_1 + TD3_2.dropLast(1) + "1"))
        assertFalse(wrongComposite.checkDigitsValid)
        val wrongTd1Composite = assertNotNull(parseMrz(TD1_1 + TD1_2.dropLast(1) + "5" + TD1_3))
        assertFalse(wrongTd1Composite.checkDigitsValid)
    }

    @Test
    fun text_that_is_not_a_zone_is_rejected() {
        assertNull(parseMrz(""))
        assertNull(parseMrz(TD3_2))
        assertNull(parseMrz(TD3_1 + TD3_2.dropLast(1)))
        assertNull(parseMrz(TD3_1 + TD3_2.dropLast(1) + "!"))
        assertNull(parseMrz((TD3_1 + TD3_2).lowercase()))
    }

    @Test
    fun finds_the_key_in_ocr_text_of_each_format() {
        assertEquals(TD3_KEY, accessKeyFromMrzText("PASSPORT\n$TD3_1\n$TD3_2\n"))
        assertEquals(TD3_KEY, accessKeyFromMrzText(TD3_2))
        assertEquals(CARD_KEY, accessKeyFromMrzText("$TD2_1\n$TD2_2"))
        assertEquals(CARD_KEY, accessKeyFromMrzText("$TD1_1\n$TD1_2\n$TD1_3"))
        val (line1, line2) = longTd1()
        assertEquals("D23145890734", accessKeyFromMrzText("$line1\n$line2\n$TD1_3")?.documentNumber)
    }

    @Test
    fun ocr_noise_is_tolerated_where_it_is_safe() {
        // Spaces, lower case, guillemets, letters for digits in the dates, and a line split in two.
        assertEquals(TD3_KEY, accessKeyFromMrzText("l898902c36uto 7408122f1204159ze184226b«««««10"))
        assertEquals(TD3_KEY, accessKeyFromMrzText("L898902C36UTO74O8I22F12O4159ZE184226B<<<<<1O"))
        assertEquals(TD3_KEY, accessKeyFromMrzText(TD3_2.take(20) + "\n" + TD3_2.drop(20)))
        assertEquals(TD3_KEY, accessKeyFromMrzText("X$TD3_2"))
    }

    @Test
    fun a_misread_never_becomes_a_key() {
        assertNull(accessKeyFromMrzText(""))
        assertNull(accessKeyFromMrzText(TD3_1))
        assertNull(accessKeyFromMrzText(TD3_2.replaceRange(0, 1, "I")))
        assertNull(accessKeyFromMrzText(TD3_2.replaceRange(13, 14, "8")))
        assertNull(accessKeyFromMrzText(TD3_2.dropLast(1) + "1"))
        assertNull(accessKeyFromMrzText("$TD1_1\n${TD1_2.replaceRange(8, 9, "2")}\n$TD1_3"))
        assertNull(accessKeyFromMrzText(TD2_2.replaceRange(0, 1, "O")))
    }

    @Test
    fun a_typed_key_needs_real_dates() {
        assertEquals(TD3_KEY.let { AccessCredential.MrzKey(it.documentNumber, "740812", "120415") },
            typedAccessKey(" l898902c3 ", "12/08/1974", "15042012"))
        assertEquals("000229", typedAccessKey("X1", "29/02/2000", "01/01/2030")?.dateOfBirth)
        assertNull(typedAccessKey("X1", "29/02/1900", "01/01/2030"))
        assertNull(typedAccessKey("X1", "31/04/1990", "01/01/2030"))
        assertNull(typedAccessKey("X1", "1/4/1990", "01/01/2030"))
        assertNull(typedAccessKey("X1", "01/13/1990", "01/01/2030"))
        assertNull(typedAccessKey("", "01/01/1990", "01/01/2030"))
        assertNull(typedAccessKey("AB-12", "01/01/1990", "01/01/2030"))
        assertNull(typedAccessKey("A".repeat(23), "01/01/1990", "01/01/2030"))
    }

    @Test
    fun a_scan_is_confirmed_by_two_agreeing_frames_in_a_row() {
        val scan = MrzScanConfirmation()
        assertNull(scan.offer(TD3_2))
        assertEquals(TD3_KEY, scan.offer(TD3_2))

        val interrupted = MrzScanConfirmation()
        assertNull(interrupted.offer(TD3_2))
        assertNull(interrupted.offer("noise"))
        assertNull(interrupted.offer(TD3_2))
        assertNull(MrzScanConfirmation().also { it.offer(TD3_2) }.offer(TD2_2))
    }
}
