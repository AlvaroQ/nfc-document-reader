package io.github.alvaroq.nfcdocumentreader.jmrtd

import io.github.alvaroq.nfcdocumentreader.AccessCredential
import io.github.alvaroq.nfcdocumentreader.AccessProtocol
import io.github.alvaroq.nfcdocumentreader.BacFallback
import io.github.alvaroq.nfcdocumentreader.BiometricEncoding
import io.github.alvaroq.nfcdocumentreader.CheckReason
import io.github.alvaroq.nfcdocumentreader.CheckStatus
import io.github.alvaroq.nfcdocumentreader.ChipAuthenticationMethod
import io.github.alvaroq.nfcdocumentreader.DataGroup
import io.github.alvaroq.nfcdocumentreader.DiagnosticStep
import io.github.alvaroq.nfcdocumentreader.DocumentFile
import io.github.alvaroq.nfcdocumentreader.DocumentReadResult
import io.github.alvaroq.nfcdocumentreader.FaceImageFormat
import io.github.alvaroq.nfcdocumentreader.ReadError
import io.github.alvaroq.nfcdocumentreader.ReadOptions
import io.github.alvaroq.nfcdocumentreader.ReadOutcome
import io.github.alvaroq.nfcdocumentreader.TrustAnchors
import io.github.alvaroq.nfcdocumentreader.engine.ChipTransport
import io.github.alvaroq.nfcdocumentreader.engine.ConnectionLostException
import io.github.alvaroq.nfcdocumentreader.engine.EngineApi
import io.github.alvaroq.nfcdocumentreader.engine.EngineRequest
import io.github.alvaroq.nfcdocumentreader.testchip.ChipBehaviour
import io.github.alvaroq.nfcdocumentreader.testchip.ChipRemovedException
import io.github.alvaroq.nfcdocumentreader.testchip.Curve
import io.github.alvaroq.nfcdocumentreader.testchip.FileId
import io.github.alvaroq.nfcdocumentreader.testchip.SimulatedChip
import io.github.alvaroq.nfcdocumentreader.testchip.TestDocument
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The engine's whole session against the simulated chip: a synthetic document, real protocols. */
@OptIn(EngineApi::class)
class SimulatedChipTest {
    private val key = AccessCredential.MrzKey("L898902C3", "740812", "120415")
    private val steps = mutableListOf<DiagnosticStep>()
    private val logged = mutableListOf<String>()

    private companion object {
        /** JMRTD verifies the signature whatever the certificate dates say. */
        val SIGNATURE_UNDER_AN_EXPIRED_CERTIFICATE = CheckStatus.PASSED
    }

    private fun read(
        chip: SimulatedChip,
        credential: AccessCredential = key,
        options: ReadOptions = ReadOptions.Default,
        engine: JmrtdEngine = JmrtdEngine(),
    ): ReadOutcome {
        val transport = object : ChipTransport {
            override val supportsExtendedLength: Boolean = true

            override fun transceive(command: ByteArray): ByteArray =
                try {
                    chip.transmit(command)
                } catch (e: ChipRemovedException) {
                    throw ConnectionLostException()
                }
        }
        var outcome: ReadOutcome? = null
        val listener = object : java.util.logging.Handler() {
            override fun publish(record: java.util.logging.LogRecord) {
                logged += "${record.level} ${record.loggerName}"
            }
            override fun flush() = Unit
            override fun close() = Unit
        }
        val root = java.util.logging.Logger.getLogger("")
        root.addHandler(listener)
        try {
            runTest {
                outcome = engine.read(EngineRequest(transport, credential, options, {}, { step, _ -> steps += step }))
            }
        } finally {
            root.removeHandler(listener)
        }
        return outcome!!
    }

    /** Whatever the scenario, the engine and the libraries under it write no log. */
    @kotlin.test.AfterTest
    fun noReadWroteALog() {
        assertEquals(emptyList(), logged.distinct())
    }

    private fun success(outcome: ReadOutcome): DocumentReadResult = assertIs<ReadOutcome.Success>(outcome, outcome.toString()).result

    @Test
    fun aDocumentWithoutPaceIsReadWithBacAndVerified() {
        val document = TestDocument.Builder().build()
        val result = success(
            read(SimulatedChip(document), options = ReadOptions { trustAnchors = TrustAnchors.Certificates(listOf(document.authorityCertificate)) }),
        )

        assertEquals(AccessProtocol.BAC, result.accessProtocol)
        assertEquals("L898902C3", result.mrz?.documentNumber)
        assertContentEquals(document.file(FileId.DG1), result.rawFiles[DocumentFile.DG1])
        assertContentEquals(document.file(FileId.DG2), result.rawFiles[DocumentFile.DG2])
        assertContentEquals(document.file(FileId.SOD), result.rawFiles[DocumentFile.SOD])
        assertNotNull(result.faceImage)
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
        assertEquals(CheckStatus.PASSED, result.verification.sodSignature.status)
        assertEquals(CheckStatus.PASSED, result.verification.trustChain.status)
        assertEquals(CheckStatus.NOT_AVAILABLE, result.verification.chipAuthenticity.status)
        assertEquals(CheckReason.NOT_SUPPORTED_BY_DOCUMENT, result.verification.chipAuthenticity.reason)
        assertEquals(ChipAuthenticationMethod.NONE, result.verification.chipAuthenticationMethod)
    }

    @Test
    fun withoutTrustAnchorsTheChainIsReportedAsNotChecked() {
        val result = success(read(SimulatedChip(TestDocument.Builder().build())))

        assertEquals(CheckStatus.PASSED, result.verification.sodSignature.status)
        assertEquals(CheckStatus.NOT_AVAILABLE, result.verification.trustChain.status)
        assertEquals(CheckReason.NO_TRUST_ANCHORS, result.verification.trustChain.reason)
    }

    @Test
    fun aDataGroupChangedAfterSigningFailsTheHashCheckOnly() {
        val document = TestDocument.Builder().build()
        val dg1 = document.file(FileId.DG1)!!
        dg1[10] = 'X'.code.toByte()
        document.replaceFile(FileId.DG1, dg1)

        val result = success(read(SimulatedChip(document)))

        assertEquals(CheckStatus.FAILED, result.verification.dataGroupHashes.status)
        assertEquals(CheckStatus.PASSED, result.verification.sodSignature.status)
    }

    @Test
    fun aWrongKeyIsRejectedAfterOneAttempt() {
        for (statusWord in listOf(0x6300, 0x6982)) {
            val chip = SimulatedChip(TestDocument.Builder().build(), ChipBehaviour().apply { wrongKeyStatus = statusWord })

            val outcome = read(chip, AccessCredential.MrzKey("L898902C3", "740812", "120416"))

            assertEquals(ReadOutcome.Failure(ReadError.CredentialRejected), outcome)
            assertEquals(1, chip.instructions.count { it == 0x84 }, "one challenge, so one key attempt")
        }
    }

    @Test
    fun aCardAccessNumberCannotOpenADocumentWithoutPace() {
        val chip = SimulatedChip(TestDocument.Builder().build())

        val outcome = read(chip, AccessCredential.Can("123456"))

        assertEquals(ReadOutcome.Failure(ReadError.CredentialNotUsable), outcome)
        assertEquals(0, chip.instructions.count { it == 0x82 })
    }

    @Test
    fun activeAuthenticationProvesTheChip() {
        val result = success(read(SimulatedChip(TestDocument.Builder().apply { activeAuthentication = true }.build())))

        assertEquals(CheckStatus.PASSED, result.verification.chipAuthenticity.status)
        assertEquals(ChipAuthenticationMethod.ACTIVE_AUTHENTICATION, result.verification.chipAuthenticationMethod)
        assertNotNull(result.activeAuthenticationSignature)
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
    }

    @Test
    fun longFilesAreReadWithExtendedLength() {
        val chip = SimulatedChip(TestDocument.Builder().build())

        success(read(chip))

        assertTrue(chip.extendedReads > 0)
        assertTrue(DiagnosticStep.EXTENDED_LENGTH_FALLBACK !in steps)
    }

    /** The refused extended read is the scenario in which JMRTD writes a warning. */
    @Test
    fun aLoggingResetAfterTheEngineExistsStillLogsNothing() {
        val engine = JmrtdEngine()
        java.util.logging.LogManager.getLogManager().reset()

        success(read(SimulatedChip(TestDocument.Builder().build(), ChipBehaviour().apply { refuseExtendedLength = true }), engine = engine))
    }

    @Test
    fun aChipRefusingExtendedLengthIsReadInShortBlocks() {
        val document = TestDocument.Builder().build()
        val chip = SimulatedChip(document, ChipBehaviour().apply { refuseExtendedLength = true })

        val result = success(read(chip))

        assertEquals(0, chip.extendedReads)
        assertTrue(DiagnosticStep.EXTENDED_LENGTH_FALLBACK in steps)
        assertContentEquals(document.file(FileId.DG2), result.rawFiles[DocumentFile.DG2])
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
    }

    @Test
    fun extendedLengthCanBeTurnedOff() {
        val chip = SimulatedChip(TestDocument.Builder().build())

        success(read(chip, options = ReadOptions { extendedLengthApdus = false }))

        assertEquals(0, chip.extendedReads)
    }

    @Test
    fun extendedLengthCutsTheCommandsOfAReadAndItsRefusalCostsLittle() {
        // A photo of the usual size for a passport: 20 kB.
        fun commands(options: ReadOptions = ReadOptions.Default, behaviour: ChipBehaviour = ChipBehaviour()): Int {
            val document = TestDocument.Builder().apply { faceImage = faceImage.copyOf(4) + ByteArray(20_000) { (it * 31).toByte() } }.build()
            val chip = SimulatedChip(document, behaviour)
            success(read(chip, options = options))
            return chip.instructions.size
        }

        val extended = commands()
        val short = commands(ReadOptions { extendedLengthApdus = false })
        val refused = commands(behaviour = ChipBehaviour().apply { refuseExtendedLength = true })
        println("EXTENDED_LENGTH_MEASURE extended=$extended short=$short refused=$refused")

        assertTrue(extended * 3 < short, "$extended commands with extended length, $short without")
        assertTrue(refused <= short + 3, "$refused commands when the chip refuses it, $short when it is off")
    }

    @Test
    fun aFaceInTheNewerBiometricContainerIsReturnedWithItsType() {
        val document = TestDocument.Builder().apply { faceInNewerContainer = true }.build()

        val result = success(read(SimulatedChip(document)))

        val face = assertNotNull(result.faceImage)
        assertEquals(BiometricEncoding.ISO_39794_5, face.encoding)
        assertEquals(FaceImageFormat.JPEG, face.format)
        assertContentEquals(TestDocument.Builder().faceImage, face.bytes)
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
    }

    @Test
    fun paceOpensTheDocumentWithTheMrzKeyOnBothCurves() {
        for (curve in Curve.entries) {
            val document = TestDocument.Builder().apply { pace = curve }.build()
            val chip = SimulatedChip(document)

            val result = success(read(chip))

            assertEquals(AccessProtocol.PACE, result.accessProtocol, curve.name)
            assertEquals(0, chip.instructions.count { it == 0x82 }, "no BAC after PACE")
            assertContentEquals(document.file(FileId.CARD_ACCESS), result.rawFiles[DocumentFile.CARD_ACCESS])
            assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
            assertEquals(CheckStatus.PASSED, result.verification.sodSignature.status)
        }
    }

    @Test
    fun paceOpensTheDocumentWithTheCardAccessNumber() {
        val chip = SimulatedChip(TestDocument.Builder().apply { pace = Curve.BRAINPOOL_P256R1 }.build())

        val result = success(read(chip, AccessCredential.Can("123456")))

        assertEquals(AccessProtocol.PACE, result.accessProtocol)
        assertEquals("L898902C3", result.mrz?.documentNumber)
    }

    @Test
    fun aWrongCardAccessNumberIsRejectedAfterOnePaceRun() {
        val chip = SimulatedChip(TestDocument.Builder().apply { pace = Curve.SECP256R1 }.build())

        val outcome = read(chip, AccessCredential.Can("654321"))

        assertEquals(ReadOutcome.Failure(ReadError.CredentialRejected), outcome)
        assertEquals(1, chip.instructions.count { it == 0x22 }, "one PACE run")
    }

    @Test
    fun aKeyRejectedInPaceIsNotPresentedAgainWithBac() {
        val chip = SimulatedChip(TestDocument.Builder().apply { pace = Curve.SECP256R1 }.build())

        val outcome = read(chip, AccessCredential.MrzKey("L898902C3", "740812", "120416"))

        assertEquals(ReadOutcome.Failure(ReadError.CredentialRejected), outcome)
        assertEquals(1, chip.instructions.count { it == 0x22 })
        assertEquals(0, chip.instructions.count { it == 0x84 || it == 0x82 }, "no BAC")
    }

    @Test
    fun withFallbackAlwaysARejectedKeyIsAlsoTriedWithBac() {
        val chip = SimulatedChip(TestDocument.Builder().apply { pace = Curve.SECP256R1 }.build())

        val outcome = read(
            chip,
            AccessCredential.MrzKey("L898902C3", "740812", "120416"),
            ReadOptions { bacFallback = BacFallback.ALWAYS },
        )

        assertEquals(ReadOutcome.Failure(ReadError.CredentialRejected), outcome)
        assertEquals(1, chip.instructions.count { it == 0x84 }, "one BAC attempt")
    }

    @Test
    fun chipAuthenticationProvesTheChipAndTheReadGoesOnUnderTheNewKeys() {
        for (curve in Curve.entries) {
            val document = TestDocument.Builder().apply { pace = curve; chipAuthentication = curve }.build()

            val result = success(read(SimulatedChip(document)))

            assertEquals(CheckStatus.PASSED, result.verification.chipAuthenticity.status, curve.name)
            assertEquals(ChipAuthenticationMethod.CHIP_AUTHENTICATION, result.verification.chipAuthenticationMethod)
            assertContentEquals(document.file(FileId.DG14), result.rawFiles[DocumentFile.DG14])
            assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
        }
    }

    // A real passport announces 3DES, wants MSE:Set KAT and refuses MSE:Set AT.
    @Test
    fun chipAuthenticationWithTripleDesProvesTheChipAndTheReadGoesOn() {
        val document = TestDocument.Builder().apply {
            pace = Curve.BRAINPOOL_P256R1; chipAuthentication = Curve.BRAINPOOL_P256R1; chipAuthenticationTripleDes = true
        }.build()

        val result = success(read(SimulatedChip(document)))

        assertEquals(CheckStatus.PASSED, result.verification.chipAuthenticity.status)
        assertEquals(ChipAuthenticationMethod.CHIP_AUTHENTICATION, result.verification.chipAuthenticationMethod)
        assertContentEquals(document.file(FileId.DG14), result.rawFiles[DocumentFile.DG14])
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
    }

    // A copy has the files of a genuine document and not its private key: it can answer
    // 9000 to the key agreement and cannot use the keys that come out of it.
    @Test
    fun aChipWithoutTheChipAuthenticationKeyFailsTheChip() {
        for (tripleDes in listOf(false, true)) {
            val document = TestDocument.Builder().apply {
                pace = Curve.BRAINPOOL_P256R1; chipAuthentication = Curve.BRAINPOOL_P256R1; chipAuthenticationTripleDes = tripleDes
            }.build()

            val result = success(read(SimulatedChip(document, ChipBehaviour().apply { cloneChipAuthentication = true })))

            assertEquals(CheckStatus.FAILED, result.verification.chipAuthenticity.status, "3DES: $tripleDes")
            assertEquals(ChipAuthenticationMethod.CHIP_AUTHENTICATION, result.verification.chipAuthenticationMethod)
            // The files of the copy are the genuine ones.
            assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
            assertEquals(CheckStatus.PASSED, result.verification.sodSignature.status)
        }
    }

    // The proof is a command the chip receives after the key agreement, never a file the engine already holds.
    @Test
    fun chipAuthenticationIsProvenByACommandSentUnderTheNewKeys() {
        for (tripleDes in listOf(false, true)) {
            val document = TestDocument.Builder().apply {
                pace = Curve.BRAINPOOL_P256R1; chipAuthentication = Curve.BRAINPOOL_P256R1; chipAuthenticationTripleDes = tripleDes
            }.build()
            val chip = SimulatedChip(document)

            val result = success(read(chip))

            assertEquals(CheckStatus.PASSED, result.verification.chipAuthenticity.status, "3DES: $tripleDes")
            val keyAgreement = chip.instructions.indexOfLast { it == 0x86 || it == 0x22 }
            assertTrue(chip.instructions.drop(keyAgreement + 1).isNotEmpty(), "3DES: $tripleDes, commands: ${chip.instructions}")
        }
    }

    // A copy that leaves out a file its signed list names must not read as a document without that file.
    @Test
    fun aFileTheSignedListNamesAndTheChipHidesFailsTheRead() {
        val document = TestDocument.Builder().apply { chipAuthentication = Curve.SECP256R1; activeAuthentication = true }.build()

        for (hidden in listOf(setOf(FileId.DG14, FileId.DG15), setOf(FileId.DG14), setOf(FileId.DG15), setOf(FileId.DG1), setOf(FileId.DG2))) {
            val outcome = read(SimulatedChip(document, ChipBehaviour().apply { hiddenFiles = hidden }))

            assertEquals(ReadOutcome.Failure(ReadError.DocumentUnsupported), outcome, "hidden: $hidden")
        }
    }

    @Test
    fun onlyTheDataGroupsAskedForAndTheKeyFilesAreSelected() {
        val document = TestDocument.Builder().apply { chipAuthentication = Curve.SECP256R1; activeAuthentication = true }.build()
        val chip = SimulatedChip(document)

        val result = success(read(chip, options = ReadOptions { dataGroups = setOf(DataGroup.DG1) }))

        assertEquals(setOf(FileId.SOD, FileId.DG1, FileId.DG14, FileId.DG15), chip.selectedFiles.toSet() - FileId.CARD_ACCESS)
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
        assertEquals(null, result.faceImage)
    }

    @Test
    fun chipAuthenticationWinsOverActiveAuthentication() {
        val document = TestDocument.Builder().apply { chipAuthentication = Curve.SECP256R1; activeAuthentication = true }.build()

        val result = success(read(SimulatedChip(document)))

        assertEquals(AccessProtocol.BAC, result.accessProtocol)
        assertEquals(ChipAuthenticationMethod.CHIP_AUTHENTICATION, result.verification.chipAuthenticationMethod)
        assertNotNull(result.activeAuthenticationSignature)
    }

    @Test
    fun aSecurityObjectSignedWithAnotherKeyFailsTheSignature() {
        val document = TestDocument.Builder().apply { signedWithAnotherKey = true }.build()

        val result = success(read(SimulatedChip(document)))

        assertEquals(CheckStatus.FAILED, result.verification.sodSignature.status)
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
    }

    @Test
    fun anAnchorOfAnotherAuthorityFailsTheChainOnly() {
        // Same authority name, another key: only the signature can tell them apart.
        val other = TestDocument.Builder().build()

        val result = success(
            read(
                SimulatedChip(TestDocument.Builder().build()),
                options = ReadOptions { trustAnchors = TrustAnchors.Certificates(listOf(other.authorityCertificate)) },
            ),
        )

        assertEquals(CheckStatus.FAILED, result.verification.trustChain.status)
        assertEquals(CheckStatus.PASSED, result.verification.sodSignature.status)
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
    }

    @Test
    fun anExpiredSignerCertificateFailsTheChainAndNotTheSignature() {
        val document = TestDocument.Builder().apply { signerCertificateExpired = true }.build()

        val result = success(
            read(SimulatedChip(document), options = ReadOptions { trustAnchors = TrustAnchors.Certificates(listOf(document.authorityCertificate)) }),
        )

        assertEquals(CheckStatus.FAILED, result.verification.trustChain.status)
        assertEquals(CheckReason.CERTIFICATE_NOT_VALID, result.verification.trustChain.reason)
        assertEquals(SIGNATURE_UNDER_AN_EXPIRED_CERTIFICATE, result.verification.sodSignature.status)
    }

    @Test
    fun aFailedActiveAuthenticationIsNotHiddenByAPassedChipAuthentication() {
        val chip = SimulatedChip(
            TestDocument.Builder().apply { chipAuthentication = Curve.SECP256R1; activeAuthentication = true }.build(),
            ChipBehaviour().apply { wrongActiveAuthenticationSignature = true },
        )

        val result = success(read(chip))

        assertEquals(CheckStatus.FAILED, result.verification.chipAuthenticity.status)
        assertEquals(CheckReason.MISMATCH, result.verification.chipAuthenticity.reason)
        assertEquals(ChipAuthenticationMethod.ACTIVE_AUTHENTICATION, result.verification.chipAuthenticationMethod)
    }

    // A key the library cannot use is not an answer from the chip: it is not a failure.
    @Test
    fun anUnusableActiveAuthenticationKeyDoesNotHideAPassedChipAuthentication() {
        val document = TestDocument.Builder().apply { chipAuthentication = Curve.SECP256R1; activeAuthentication = true }.build()
        document.replaceFile(FileId.DG15, byteArrayOf(0x6F, 0x02, 0x01, 0x02))

        val result = success(read(SimulatedChip(document)))

        assertEquals(CheckStatus.PASSED, result.verification.chipAuthenticity.status)
        assertEquals(ChipAuthenticationMethod.CHIP_AUTHENTICATION, result.verification.chipAuthenticationMethod)
    }

    @Test
    fun anUnusableActiveAuthenticationKeyAloneIsReportedAsNotChecked() {
        val document = TestDocument.Builder().apply { activeAuthentication = true }.build()
        document.replaceFile(FileId.DG15, byteArrayOf(0x6F, 0x02, 0x01, 0x02))

        val result = success(read(SimulatedChip(document)))

        assertEquals(CheckStatus.NOT_AVAILABLE, result.verification.chipAuthenticity.status)
        assertEquals(CheckReason.DATA_UNREADABLE, result.verification.chipAuthenticity.reason)
        assertEquals(ChipAuthenticationMethod.NONE, result.verification.chipAuthenticationMethod)
    }

    @Test
    fun anUnreadableSecurityFileIsNotReportedAsADocumentWithoutProtection() {
        val document = TestDocument.Builder().apply { chipAuthentication = Curve.SECP256R1 }.build()
        document.replaceFile(FileId.DG14, byteArrayOf(0x6E, 0x02, 0x01, 0x02))

        val result = success(read(SimulatedChip(document)))

        assertEquals(CheckStatus.NOT_AVAILABLE, result.verification.chipAuthenticity.status)
        assertEquals(CheckReason.DATA_UNREADABLE, result.verification.chipAuthenticity.reason)
        assertEquals(ChipAuthenticationMethod.NONE, result.verification.chipAuthenticationMethod)
    }

    @Test
    fun aWrongActiveAuthenticationAnswerFailsTheChip() {
        val chip = SimulatedChip(
            TestDocument.Builder().apply { activeAuthentication = true }.build(),
            ChipBehaviour().apply { wrongActiveAuthenticationSignature = true },
        )

        val result = success(read(chip))

        assertEquals(CheckStatus.FAILED, result.verification.chipAuthenticity.status)
        assertEquals(CheckStatus.PASSED, result.verification.dataGroupHashes.status)
    }

    @Test
    fun aPaceFailureThatIsNotARejectionFallsBackToBac() {
        val chip = SimulatedChip(
            TestDocument.Builder().apply { pace = Curve.SECP256R1 }.build(),
            ChipBehaviour().apply { paceSetupStatus = 0x6A80 },
        )

        val result = success(read(chip))

        assertEquals(AccessProtocol.BAC, result.accessProtocol)
        assertEquals(1, chip.instructions.count { it == 0x84 }, "one BAC attempt")
        assertTrue(DiagnosticStep.PACE_FAILED in steps)
    }

    @Test
    fun withFallbackNeverAFailedPaceIsNotFollowedByBac() {
        val chip = SimulatedChip(
            TestDocument.Builder().apply { pace = Curve.SECP256R1 }.build(),
            ChipBehaviour().apply { paceSetupStatus = 0x6A80 },
        )

        val outcome = read(chip, options = ReadOptions { bacFallback = BacFallback.NEVER })

        assertEquals(ReadOutcome.Failure(ReadError.DocumentUnsupported), outcome)
        assertEquals(0, chip.instructions.count { it == 0x84 || it == 0x82 }, "no BAC")
    }

    @Test
    fun withFallbackNeverADocumentWithoutPaceIsStillOpenedWithBac() {
        val result = success(read(SimulatedChip(TestDocument.Builder().build()), options = ReadOptions { bacFallback = BacFallback.NEVER }))

        assertEquals(AccessProtocol.BAC, result.accessProtocol)
    }

    @Test
    fun aRejectedKeyLeavesNoHolderDataInTheOutcome() {
        val outcome = read(SimulatedChip(TestDocument.Builder().build()), AccessCredential.MrzKey("L898902C3", "740812", "120416"))

        val text = outcome.toString() + steps.joinToString()
        for (secret in listOf("L898902C3", "740812", "120416", "ERIKSSON")) assertTrue(secret !in text, "outcome and trace steps carry no document data")
    }

    @Test
    fun aDocumentRemovedHalfwayIsAConnectionLoss() {
        val chip = SimulatedChip(TestDocument.Builder().build(), ChipBehaviour().apply { removeAfterCommands = 8 })

        // The engine signals it; the core turns it into ReadError.ConnectionLost or a retry.
        assertFailsWith<ConnectionLostException> { read(chip) }
    }
}
