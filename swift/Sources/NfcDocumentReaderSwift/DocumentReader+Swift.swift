@_exported import NfcDocumentReader

/*
 * The Swift face of the library. The Kotlin framework is usable as it is;
 * this adds the names and the cancellation a Swift caller expects.
 */

public extension DocumentReader {
    /// A reader that uses the gmrtd engine and the system NFC sheet.
    ///
    /// The application needs the NFC tag reading capability, the
    /// `NFCReaderUsageDescription` text and `A0000002471001` under
    /// `com.apple.developer.nfc.readersession.iso7816.select-identifiers`.
    static func gmrtd(polling: IosPolling = .iso14443) -> DocumentReader {
        GmrtdDocumentReaderKt.GmrtdDocumentReader(polling: polling)
    }

    /// Waits for a document, reads it and returns what happened.
    ///
    /// One call is one attempt and one system NFC sheet. A failed read is a
    /// `ReadOutcome.Failure`, never a thrown error. Cancelling the task closes
    /// the sheet, sends nothing more to the document and returns
    /// `ReadError.Cancelled`.
    ///
    /// - Parameter onProgress: called from the reading thread, not the main
    ///   one: hop to the main actor before touching the interface.
    @MainActor
    func read(
        with credential: AccessCredential,
        options: ReadOptions = ReadOptions.companion.Default,
        onProgress: @escaping @Sendable (ReadProgress) -> Void = { _ in }
    ) async -> ReadOutcome {
        let attempt = doNewAttempt(credential: credential, options: options)
        return await withTaskCancellationHandler {
            do {
                return try await attempt.run(onProgress: onProgress)
            } catch {
                // The attempt is new and nothing cancels its coroutine, so
                // this is not expected. The type name only, never a message.
                return ReadOutcome.Failure(error: ReadError.Unexpected(kind: String(describing: type(of: error))))
            }
        } onCancel: {
            attempt.cancel()
        }
    }
}

/*
 * These Kotlin objects do not change after they are built and Kotlin shares
 * them between threads safely, so they may cross actors. The byte arrays
 * inside a result are the caller's own copy: do not write to them.
 */
extension DocumentReader: @unchecked Sendable {}
extension AccessCredential: @unchecked Sendable {}
extension ReadOptions: @unchecked Sendable {}
extension ReadOutcome: @unchecked Sendable {}
extension ReadError: @unchecked Sendable {}
extension ReadProgress: @unchecked Sendable {}

public extension AccessCredential {
    /// The card access number printed on the document, or nil when it is not six digits.
    ///
    /// Use this and not `AccessCredential.Can(number:)`: that initializer
    /// stops the application when the value is not six digits.
    static func can(_ number: String) -> AccessCredential.Can? {
        guard number.utf8.count == 6, number.utf8.allSatisfy({ $0 >= 0x30 && $0 <= 0x39 }) else { return nil }
        return AccessCredential.Can(number: number)
    }

    /// The access key from the MRZ lines of the document, or nil when they are not a valid MRZ.
    static func mrz(text: String) -> AccessCredential.MrzKey? {
        MrzParserKt.accessKeyFromMrzText(text: text)
    }

    /// The access key from what a person typed, or nil when a value is not usable.
    static func mrz(number: String, birthDate: String, expiryDate: String) -> AccessCredential.MrzKey? {
        MrzParserKt.typedAccessKey(number: number, birthDate: birthDate, expiryDate: expiryDate)
    }
}
