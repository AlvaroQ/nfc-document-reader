package io.github.alvaroq.nfcdocumentreader.app

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview as CameraPreview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android camera: CameraX for the preview and the frames, ML Kit text
 * recognition with the bundled Latin model for the text (no download, no
 * network). Frames are analysed on a background thread, only the latest one
 * is kept while one is being analysed, each is closed as soon as the
 * recogniser is done with it, and none is stored: only the recognised text
 * leaves this class.
 */
class AndroidMrzCamera(private val activity: ComponentActivity) : MrzCamera {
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
        var granted by remember { mutableStateOf(hasPermission()) }
        val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { result ->
            if (result) granted = true else currentOnProblem(CameraProblem.PERMISSION_DENIED)
        }
        LaunchedEffect(Unit) { if (!granted) request.launch(Manifest.permission.CAMERA) }
        if (!granted) return

        var camera by remember { mutableStateOf<Camera?>(null) }
        val previewView = remember {
            // A texture view: the guide frame is drawn above it by Compose.
            PreviewView(activity).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        }

        DisposableEffect(previewView) {
            val analysisExecutor = Executors.newSingleThreadExecutor()
            val mainExecutor = ContextCompat.getMainExecutor(activity)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val providerFuture = ProcessCameraProvider.getInstance(activity)
            var provider: ProcessCameraProvider? = null
            val released = AtomicBoolean(false)

            providerFuture.addListener({
                if (released.get()) return@addListener
                try {
                    val bound = providerFuture.get()
                    provider = bound
                    if (!bound.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                        currentOnProblem(CameraProblem.UNAVAILABLE)
                        return@addListener
                    }
                    val preview = CameraPreview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val analysis = ImageAnalysis.Builder()
                        // A text line needs more than the default 640x480.
                        .setResolutionSelector(
                            ResolutionSelector.Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                                )
                                .build(),
                        )
                        // While a frame is analysed, the newest one waits and older ones are dropped.
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(analysisExecutor) { proxy ->
                        val media = proxy.image
                        if (media == null || released.get()) {
                            proxy.close()
                            return@setAnalyzer
                        }
                        // The frame is closed when recognition ends, whatever the outcome.
                        recognizer.process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
                            .addOnSuccessListener(mainExecutor) { result -> if (!released.get()) currentOnText(result.text) }
                            .addOnCompleteListener { proxy.close() }
                    }
                    bound.unbindAll()
                    camera = bound.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    currentOnTorchAvailable(camera?.cameraInfo?.hasFlashUnit() == true)
                } catch (_: Exception) {
                    // No camera, camera in use or disabled by policy: the class is not shown, it could carry a path.
                    currentOnProblem(CameraProblem.UNAVAILABLE)
                }
            }, mainExecutor)

            onDispose {
                released.set(true)
                camera?.cameraControl?.enableTorch(false)
                provider?.unbindAll()
                analysisExecutor.shutdown()
                recognizer.close()
                camera = null
            }
        }

        LaunchedEffect(camera, torch) { camera?.cameraControl?.enableTorch(torch) }

        AndroidView(factory = { previewView }, modifier = modifier)
    }

    private fun hasPermission(): Boolean =
        activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
}
