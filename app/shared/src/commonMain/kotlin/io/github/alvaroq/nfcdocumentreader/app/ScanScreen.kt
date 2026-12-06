package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.alvaroq.nfcdocumentreader.AccessCredential

/**
 * The camera screen. It owns one [MrzScanSession]; leaving it closes the
 * session, which drops the key and the last frame, and releases the camera.
 * [onKey] gets the confirmed key once, [onClose] leaves without one.
 */
@Composable
internal fun ScanScreen(camera: MrzCamera, onKey: (AccessCredential.MrzKey) -> Unit, onClose: () -> Unit) {
    val session = remember { MrzScanSession() }
    DisposableEffect(session) { onDispose { session.close() } }
    val state by session.state.collectAsState()
    var torch by remember { mutableStateOf(false) }
    var torchAvailable by remember { mutableStateOf(false) }

    (state as? ScanState.Confirmed)?.let { confirmed ->
        LaunchedEffect(confirmed) { onKey(confirmed.key) }
    }

    // On iOS the camera is a native view drawn over Compose that takes the touches: no control may sit on
    // top of the preview, so the bars are above and below it.
    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("‹  Back", color = Color.White, fontSize = 16.sp) }
            Spacer(Modifier.weight(1f))
            if (state == ScanState.Scanning && torchAvailable) {
                TextButton(onClick = { torch = !torch }) { Text(if (torch) "Torch off" else "Torch on", color = Color.White) }
            }
        }
        when (val current = state) {
            ScanState.Scanning -> {
                Text(
                    "Place the data page inside the frame, with the two lines of letters and numbers at the bottom.",
                    color = Color.White, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    camera.Preview(
                        torch = torch,
                        onText = session::onText,
                        onTorchAvailable = { torchAvailable = it },
                        onProblem = session::onProblem,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // The guide: the data page of a passport has this shape (seen on Android; iOS may draw the
                    // native preview over it).
                    Box(
                        Modifier.align(Alignment.Center).fillMaxWidth(0.92f).aspectRatio(GUIDE_ASPECT)
                            .border(3.dp, Color.White, RoundedCornerShape(12.dp)),
                    )
                }
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Type it instead") }
                }
            }
            is ScanState.Problem ->
                Column(
                    Modifier.fillMaxWidth().weight(1f).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    Text(scanProblemMessage(current.problem), color = Color.White)
                    Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Back to the form") }
                    OutlinedButton(onClick = session::restart, modifier = Modifier.fillMaxWidth()) { Text("Try again", color = Color.White) }
                }
            is ScanState.Confirmed, ScanState.Closed -> Unit
        }
    }
}

private const val GUIDE_ASPECT = 1.42f
