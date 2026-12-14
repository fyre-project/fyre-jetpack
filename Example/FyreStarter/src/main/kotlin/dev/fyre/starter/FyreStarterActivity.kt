package dev.fyre.starter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreMemoryPressureBridge
import dev.fyre.jetpack.core.FyreReachabilityMonitor
import dev.fyre.jetpack.core.FyreTabSession
import dev.fyre.jetpack.core.FyreView

/**
 * Minimal Activity bootstrapping [FyreEngine], [FyreReachabilityMonitor],
 * [FyreMemoryPressureBridge], and [FyreView] against [StarterRoutes].
 */
class FyreStarterActivity : ComponentActivity() {
    private var host: LocalVMLMockHost? = null
    private var engine: FyreEngine? = null
    private var reachability: FyreReachabilityMonitor? = null
    private var memoryBridge: FyreMemoryPressureBridge? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appContext = applicationContext
        val localHost = StarterRoutes.createConfiguredHost()
        val fyreEngine = FyreEngine(
            host = localHost,
            appContext = appContext,
        )
        val reachabilityMonitor = FyreReachabilityMonitor.forContext(appContext, startImmediately = true)
        val pressureBridge = FyreMemoryPressureBridge.register(application, fyreEngine)

        host = localHost
        engine = fyreEngine
        reachability = reachabilityMonitor
        memoryBridge = pressureBridge

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var session by remember { mutableStateOf<FyreTabSession?>(null) }

                    LaunchedEffect(fyreEngine) {
                        fyreEngine.start()
                        session = fyreEngine.openTab(initialURL = StarterRoutes.HOME_URL)
                    }

                    session?.let { active ->
                        FyreView(
                            session = active,
                            modifier = Modifier.fillMaxSize(),
                            reachability = reachabilityMonitor,
                            autoReloadOnReconnect = true,
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        reachability?.stop()
        reachability = null
        memoryBridge?.let {
            try {
                application.unregisterComponentCallbacks(it)
            } catch (_: Throwable) {
            }
        }
        memoryBridge = null
        val hostToClose = host
        host = null
        val engineToShutdown = engine
        engine = null
        if (engineToShutdown != null) {
            engineToShutdown.shutdownAsync {
                hostToClose?.close()
            }
        } else {
            hostToClose?.close()
        }
    }
}
