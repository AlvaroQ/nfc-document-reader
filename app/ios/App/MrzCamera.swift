import AVFoundation
import NfcDocumentReaderShared
import UIKit
import Vision

/// The camera of the app: AVFoundation for the frames, Vision for the text.
/// Only recognised text leaves this file, and only to the Kotlin listener, on
/// the main thread. No frame is stored, no text is logged or sent.
final class SwiftMrzCameraFactory: NSObject, NativeMrzCameraFactory {
    func create(listener: NativeMrzListener) -> NativeMrzCamera {
        MrzCameraSession(listener: listener)
    }
}

/// A view whose layer is the preview layer.
private final class PreviewView: UIView {
    override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }

    /// Called on the main thread whenever the layout, hence maybe the orientation, changes.
    var onLayout: (() -> Void)?

    override func layoutSubviews() {
        super.layoutSubviews()
        onLayout?()
    }
}

private final class MrzCameraSession: NSObject, NativeMrzCamera, AVCaptureVideoDataOutputSampleBufferDelegate {
    private let listener: NativeMrzListener
    private let preview = PreviewView()
    private let session = AVCaptureSession()
    private let output = AVCaptureVideoDataOutput()
    // One serial queue for the session and the frames: frames are handled one at a time.
    private let queue = DispatchQueue(label: "mrz.camera", qos: .userInitiated)
    private var device: AVCaptureDevice?

    // One request for the whole session, reused for every frame. Used on `queue` only.
    private let request: VNRecognizeTextRequest = {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        // The zone is not a word: a dictionary would "correct" the filler characters and the digits.
        request.usesLanguageCorrection = false
        return request
    }()

    // Shared between the main thread (writes) and `queue` (reads).
    private let lock = NSLock()
    private var orientation: CGImagePropertyOrientation = .right
    private var stopped = false
    private var lastFrame = Date.distantPast

    var view: UIView { preview }

    init(listener: NativeMrzListener) {
        self.listener = listener
        super.init()
        preview.previewLayer.videoGravity = .resizeAspectFill
        preview.previewLayer.session = session
        preview.onLayout = { [weak self] in self?.updateOrientation() }
        start()
    }

    // MARK: Start

    private func start() {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            configureAndRun()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    guard let self, !self.isStopped else { return }
                    if granted { self.configureAndRun() } else { self.listener.onProblem(permissionDenied: true) }
                }
            }
        default:
            listener.onProblem(permissionDenied: true)
        }
    }

    private func configureAndRun() {
        // The back wide camera, chosen explicitly: the default device may be another lens or the front one.
        guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back),
              let input = try? AVCaptureDeviceInput(device: device)
        else {
            listener.onProblem(permissionDenied: false)
            return
        }
        self.device = device
        session.beginConfiguration()
        if session.canSetSessionPreset(.hd1280x720) { session.sessionPreset = .hd1280x720 }
        guard session.canAddInput(input), session.canAddOutput(output) else {
            session.commitConfiguration()
            listener.onProblem(permissionDenied: false)
            return
        }
        session.addInput(input)
        // Late frames are dropped, never queued: the text of an old frame is of no use.
        output.alwaysDiscardsLateVideoFrames = true
        output.setSampleBufferDelegate(self, queue: queue)
        session.addOutput(output)
        session.commitConfiguration()

        updateOrientation()
        listener.onTorchAvailable(available: device.hasTorch && device.isTorchAvailable)
        queue.async { [session] in session.startRunning() }
    }

    private var isStopped: Bool {
        lock.lock(); defer { lock.unlock() }
        return stopped
    }

    // MARK: Orientation

    /// The orientation of the interface (portrait only today, but derived, not assumed).
    private func updateOrientation() {
        let interface = preview.window?.windowScene?.interfaceOrientation ?? .portrait
        // The sensor of the back camera is fixed in landscape; the image must be turned to the interface.
        let image: CGImagePropertyOrientation
        let angle: CGFloat
        switch interface {
        case .landscapeRight: image = .up; angle = 0
        case .landscapeLeft: image = .down; angle = 180
        case .portraitUpsideDown: image = .left; angle = 270
        default: image = .right; angle = 90
        }
        lock.lock(); orientation = image; lock.unlock()
        if let connection = preview.previewLayer.connection {
            if #available(iOS 17.0, *) {
                if connection.isVideoRotationAngleSupported(angle) { connection.videoRotationAngle = angle }
            } else if connection.isVideoOrientationSupported {
                switch interface {
                case .landscapeRight: connection.videoOrientation = .landscapeRight
                case .landscapeLeft: connection.videoOrientation = .landscapeLeft
                case .portraitUpsideDown: connection.videoOrientation = .portraitUpsideDown
                default: connection.videoOrientation = .portrait
                }
            }
        }
    }

    // MARK: Frames (on `queue`)

    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        lock.lock()
        let skip = stopped || Date().timeIntervalSince(lastFrame) < 0.15
        let orientation = self.orientation
        if !skip { lastFrame = Date() }
        lock.unlock()
        // About six frames a second are enough for a printed zone, and spare the battery.
        guard !skip, let pixels = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        let handler = VNImageRequestHandler(cvPixelBuffer: pixels, orientation: orientation, options: [:])
        guard (try? handler.perform([request])) != nil else { return }
        let observations = (request.results ?? []).sorted { $0.boundingBox.midY > $1.boundingBox.midY }
        let text = observations.compactMap { $0.topCandidates(1).first?.string }.joined(separator: "\n")
        guard !text.isEmpty else { return }
        DispatchQueue.main.async { [weak self] in
            guard let self, !self.isStopped else { return }
            self.listener.onText(text: text)
        }
    }

    // MARK: NativeMrzCamera

    func setTorch(on: Bool) {
        guard let device, device.hasTorch, device.isTorchAvailable, !isStopped else { return }
        do {
            try device.lockForConfiguration()
            device.torchMode = on ? .on : .off
            device.unlockForConfiguration()
        } catch {
            // The torch is a convenience: the scan goes on without it.
        }
    }

    func stop() {
        lock.lock()
        let already = stopped
        stopped = true
        lock.unlock()
        guard !already else { return }
        setTorchOffAfterStop()
        preview.onLayout = nil
        output.setSampleBufferDelegate(nil, queue: nil)
        queue.async { [session] in
            if session.isRunning { session.stopRunning() }
        }
    }

    private func setTorchOffAfterStop() {
        guard let device, device.hasTorch, (try? device.lockForConfiguration()) != nil else { return }
        device.torchMode = .off
        device.unlockForConfiguration()
    }
}
