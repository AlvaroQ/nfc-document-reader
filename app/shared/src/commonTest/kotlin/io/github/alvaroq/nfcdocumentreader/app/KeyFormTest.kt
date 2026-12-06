package io.github.alvaroq.nfcdocumentreader.app

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeyFormTest {
    @Test
    fun mrzFieldsBecomeAKeyWithDatesAsYyMmDd() {
        val form = KeyForm(number = " ab 123456 ", birthDate = "31/01/1990", expiryDate = "15/06/2030")

        assertEquals(AccessCredential.MrzKey("AB123456", "900131", "300615"), form.credential())
    }

    @Test
    fun aTypedCardAccessNumberIsUsedAndTheOtherFieldsAreIgnored() {
        val form = KeyForm(number = "not a number!", birthDate = "x", expiryDate = "y", can = " 123456 ")

        assertEquals(AccessCredential.Can("123456"), form.credential())
    }

    @Test
    fun aCardAccessNumberOfTheWrongShapeIsRejectedEvenWhenTheFieldsAreValid() {
        val valid = KeyForm(number = "AB123456", birthDate = "31/01/1990", expiryDate = "15/06/2030")

        assertNull(valid.copy(can = "12345").credential())
        assertNull(valid.copy(can = "12345a").credential())
        assertNull(valid.copy(can = "1234567").credential())
    }

    @Test
    fun missingOrImpossibleFieldsGiveNoKey() {
        val valid = KeyForm(number = "AB123456", birthDate = "31/01/1990", expiryDate = "15/06/2030")

        assertNull(KeyForm().credential())
        assertNull(valid.copy(number = "").credential())
        assertNull(valid.copy(number = "AB-1234").credential())
        assertNull(valid.copy(birthDate = "31/02/1990").credential())
        assertNull(valid.copy(expiryDate = "").credential())
    }

    @Test
    fun theHintNamesBothWaysToTypeTheKey() {
        assertEquals(
            "Type the document number and both dates, or the six digits of the card access number.",
            KEY_HINT,
        )
    }
}
