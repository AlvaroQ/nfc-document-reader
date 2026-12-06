package io.github.alvaroq.nfcdocumentreader.app.android

import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.alvaroq.nfcdocumentreader.app.AndroidMrzCamera
import io.github.alvaroq.nfcdocumentreader.app.AndroidReaderPlatform
import io.github.alvaroq.nfcdocumentreader.app.App
import io.github.alvaroq.nfcdocumentreader.app.ReaderController
import io.github.alvaroq.nfcdocumentreader.app.demoEndingFromArgument

/**
 * Hosts the shared screen. Everything read stays on it, in memory: nothing is
 * logged, stored or sent, and the window cannot be captured.
 */
class MainActivity : ComponentActivity() {
    private lateinit var controller: ReaderController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots, no screen recording, no picture in the recent-apps list.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        controller = ReaderController(AndroidReaderPlatform(this))
        // Demo mode only in a debuggable build. While a demo is on screen (the fictional specimen only), screen
        // captures are allowed for promotional material; everything else keeps FLAG_SECURE.
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        setContent {
            if (debuggable) {
                val state by controller.state.collectAsState()
                val showingDemo = state.showingDemo
                LaunchedEffect(showingDemo) {
                    if (showingDemo) {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
            // `--es demoEnding partial` plays a demo by itself (debuggable builds only), for captures.
            App(controller, AndroidMrzCamera(this), demoMode = debuggable, autoDemo = demoEndingFromArgument(intent.getStringExtra("demoEnding")))
        }
    }

    override fun onResume() {
        super.onResume()
        controller.onForeground()
    }

    override fun onPause() {
        controller.onBackground()
        super.onPause()
    }

    override fun onDestroy() {
        controller.close()
        super.onDestroy()
    }
}
