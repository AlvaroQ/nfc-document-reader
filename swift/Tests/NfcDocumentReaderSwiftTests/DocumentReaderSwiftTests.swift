import XCTest
import NfcDocumentReaderSwift

/// Runs on the simulator, which has no NFC: what is proven is the Swift layer
/// and that the framework with the Go code loads and answers.
final class DocumentReaderSwiftTests: XCTestCase {
    // The specimen of ICAO Doc 9303 part 4, not a real document.
    private let key = AccessCredential.mrz(number: "L898902C3", birthDate: "12/08/1974", expiryDate: "15/04/2012")

    func testTheGmrtdReaderIsBuilt() {
        XCTAssertEqual("gmrtd", DocumentReader.gmrtd().engineName)
    }

    func testAnUnusableKeyIsNil() {
        XCTAssertNotNil(key)
        XCTAssertNil(AccessCredential.mrz(number: "", birthDate: "12/08/1974", expiryDate: "15/04/2012"))
        XCTAssertNil(AccessCredential.mrz(text: "not an MRZ"))
    }

    func testATypedKeyNeedsRealDates() {
        XCTAssertNotNil(AccessCredential.mrz(number: "L898902C3", birthDate: "12/08/1974", expiryDate: "15/04/2012"))
        XCTAssertNil(AccessCredential.mrz(number: "L898902C3", birthDate: "31/02/1974", expiryDate: "15/04/2012"))
    }

    func testACardAccessNumberIsSixDigits() {
        XCTAssertEqual("123456", AccessCredential.can("123456")?.number)
        for wrong in ["", "12345", "1234567", "12345a", "１２３４５６", "١٢٣٤٥٦", "12 456"] {
            XCTAssertNil(AccessCredential.can(wrong), wrong)
        }
    }

    @MainActor
    func testAReadWithoutNfcIsAFailureAndDoesNotThrow() async throws {
        let outcome = await DocumentReader.gmrtd().read(with: try XCTUnwrap(key))

        let failure = try XCTUnwrap(outcome as? ReadOutcome.Failure)
        XCTAssertTrue(failure.error is ReadError.NfcUnsupported, "\(type(of: failure.error))")
    }

    @MainActor
    func testATaskCancelledBeforeTheReadStartsReturnsCancelled() async throws {
        let credential = try XCTUnwrap(key)
        let task = Task { @MainActor in
            // Cancelled before the read starts: the attempt must not begin.
            await Task.yield()
            return await DocumentReader.gmrtd().read(with: credential)
        }
        task.cancel()

        let outcome = await task.value

        let failure = try XCTUnwrap(outcome as? ReadOutcome.Failure)
        XCTAssertTrue(failure.error is ReadError.Cancelled, "\(type(of: failure.error))")
    }

    /// An outcome leaves the main actor, and progress is reported off it.
    func testAnOutcomeCrossesActors() async throws {
        let credential = try XCTUnwrap(key)

        let outcome = await Task.detached {
            await DocumentReader.gmrtd().read(with: credential, onProgress: { _ in })
        }.value

        XCTAssertTrue(outcome is ReadOutcome.Failure)
    }
}
