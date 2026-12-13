package dev.fyre.starter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appContext = applicationContext
        val engine = FyreEngine(
            host = StarterRoutes.createConfiguredHost(),
            appContext = appContext,
        )
        val reachability = FyreReachabilityMonitor.forContext(appContext, startImmediately = true)
        val memoryBridge = FyreMemoryPressureBridge.register(application, engine)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var session by remember { mutableStateOf<FyreTabSession?>(null) }

                    LaunchedEffect(engine) {
                        engine.start()
                        session = engine.openTab(initialURL = StarterRoutes.HOME_URL)
                    }

                    DisposableEffect(engine, reachability, memoryBridge) {
                        onDispose {
                            reachability.stop()
                            application.unregisterComponentCallbacks(memoryBridge)
                        }
                    }

                    session?.let { active ->
                        FyreView(
                            session = active,
                            modifier = Modifier.fillMaxSize(),
                            reachability = reachability,
                            autoReloadOnReconnect = true,
                        )
                    }
                }
            }
        }
    }
}
