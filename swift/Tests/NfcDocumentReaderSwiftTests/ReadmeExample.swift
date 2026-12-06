import NfcDocumentReaderSwift

/// The Swift example of the repository README ("Use (iOS)"), as it is written
/// there, inside a function. It is never called: it is here so that the test
/// target stops compiling when the example and the Swift layer drift apart.
/// The `checkReadmeSwiftExample` Gradle task fails when the README block and
/// this file differ: keep them in step.
func readmeIosExample(mrzLines: String) {
    let reader = DocumentReader.gmrtd()
    guard let key = AccessCredential.mrz(text: mrzLines) else { return }
    // or AccessCredential.can("123456"), or .mrz(number:birthDate:expiryDate:)

    let task = Task { @MainActor in
        switch await reader.read(with: key, onProgress: { progress in /* reading thread */ }) {
        case let success as ReadOutcome.Success:
            let photo = success.result.faceImage?.data()   // Data, as stored in the document
        case let failure as ReadOutcome.Failure:
            break                                           // failure.error is a ReadError
        default:
            break
        }
    }
    // task.cancel() closes the system sheet and sends nothing more to the document.
    _ = task
}
