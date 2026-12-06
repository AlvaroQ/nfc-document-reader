import NfcDocumentReaderShared
import SwiftUI

/// Hosts the shared Compose screen. The screen, the reading and everything
/// shown are in the Kotlin framework built from `app/shared`.
@main
struct NfcDocumentReaderAppMain: App {
    var body: some Scene {
        WindowGroup {
            // Compose applies the safe area itself (safeDrawingPadding); SwiftUI must not add it a second time.
            ComposeScreen().ignoresSafeArea()
        }
    }
}

private struct ComposeScreen: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(cameraFactory: SwiftMrzCameraFactory())
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
