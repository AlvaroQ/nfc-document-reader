package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import platform.UIKit.UIView

/**
 * What the Swift side tells Kotlin. Every call is made on the main thread:
 * the session of [MrzScanSession] is not thread-safe.
 */
interface NativeMrzListener {
    /** The raw text recognised in one frame. */
    fun onText(text: String)

    fun onTorchAvailable(available: Boolean)

    /** The camera cannot be used; [permissionDenied] tells why (otherwise: no usable camera). */
    fun onProblem(permissionDenied: Boolean)
}

/** One running camera, created by Swift: AVFoundation and Vision live there. */
interface NativeMrzCamera {
    /** The preview. */
    val view: UIView

    fun setTorch(on: Boolean)

    /** Stops the session and the recognition, switches the torch off and drops the references. Called once. */
    fun stop()
}

/** Implemented in Swift (`app/ios/App/MrzCamera.swift`): starts a camera that reports to [listener]. */
interface NativeMrzCameraFactory {
    fun create(listener: NativeMrzListener): NativeMrzCamera
}

/**
 * iOS camera. The capture, the recognition and the permission are written in
 * Swift because AVFoundation and Vision are Swift/Objective-C frameworks with
 * delegate queues, sample buffers and ARC ownership rules that Kotlin/Native
 * would only reach through verbose, harder to review interop; the build of the
 * Xcode project compiles and checks them. Kotlin owns the screen and the
 * logic. Only recognised text crosses this boundary.
 */
class IosMrzCamera(private val factory: NativeMrzCameraFactory) : MrzCamera {
    @Composable
    override fun Preview(
        torch: Boolean,
        onText: (String) -> Unit,
        onTorchAvailable: (Boolean) -> Unit,
        onProblem: (CameraProblem) -> Unit,
        modifier: Modifier,
    ) {
        val currentOnText by rememberUpdatedState(onText)
        val currentOnTorchAvailable by rememberUpdatedState(onTorchAvailable)
        val currentOnProblem by rememberUpdatedState(onProblem)
        val camera = remember {
            factory.create(
                object : NativeMrzListener {
                    override fun onText(text: String) = currentOnText(text)

                    override fun onTorchAvailable(available: Boolean) = currentOnTorchAvailable(available)

                    override fun onProblem(permissionDenied: Boolean) =
                        currentOnProblem(if (permissionDenied) CameraProblem.PERMISSION_DENIED else CameraProblem.UNAVAILABLE)
                },
            )
        }
        DisposableEffect(camera) { onDispose { camera.stop() } }
        LaunchedEffect(camera, torch) { camera.setTorch(torch) }
        UIKitView(factory = { camera.view }, modifier = modifier)
    }
}
