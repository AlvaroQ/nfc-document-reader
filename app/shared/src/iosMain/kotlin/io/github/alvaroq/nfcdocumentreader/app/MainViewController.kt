package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIViewController
import kotlin.native.Platform

/**
 * The view controller the Xcode project shows. The system owns the NFC session: nothing to start or stop here.
 * [cameraFactory] is the Swift camera; null leaves the typed form only.
 */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
@Suppress("FunctionName")
fun MainViewController(cameraFactory: NativeMrzCameraFactory?): UIViewController = ComposeUIViewController {
    val controller = remember { ReaderController(IosReaderPlatform()) }
    DisposableEffect(controller) { onDispose { controller.close() } }
    val camera = remember(cameraFactory) { cameraFactory?.let { IosMrzCamera(it) } }
    // Demo mode only in a debug binary (Xcode Debug configuration).
    // `-demoEnding partial` as a launch argument plays a demo by itself (debug binary only), for captures.
    val arguments = NSProcessInfo.processInfo.arguments.map { it.toString() }
    val autoDemo = demoEndingFromArgument(arguments.getOrNull(arguments.indexOf("-demoEnding") + 1).takeIf { "-demoEnding" in arguments })
    App(controller, camera, demoMode = Platform.isDebugBinary, autoDemo = autoDemo)
}
