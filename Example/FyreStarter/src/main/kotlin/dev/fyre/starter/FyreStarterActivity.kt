package dev.fyre.starter

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreMemoryPressureBridge
import dev.fyre.jetpack.core.FyreReachabilityMonitor
import dev.fyre.jetpack.core.FyreTabSession
import dev.fyre.jetpack.core.FyreView

/**
 * Configuration-change-surviving [AndroidViewModel] holding the live [FyreEngine],
 * [LocalVMLMockHost], [FyreReachabilityMonitor], [FyreMemoryPressureBridge], and active
 * [FyreTabSession] across Android Activity rotations and theme/fold transitions.
 */
class FyreStarterViewModel(application: Application) : AndroidViewModel(application) {
    private val host: LocalVMLMockHost = StarterRoutes.createConfiguredHost()
    val engine: FyreEngine = FyreEngine(
        host = host,
        appContext = application.applicationContext,
    )
    val reachability: FyreReachabilityMonitor = FyreReachabilityMonitor.forContext(
        application.applicationContext,
        startImmediately = true,
    )
    private val memoryBridge: FyreMemoryPressureBridge =
        FyreMemoryPressureBridge.register(application, engine)

    var session: FyreTabSession? by mutableStateOf(null)
        private set

    suspend fun ensureStarted() {
        if (!engine.isStarted) {
            engine.start()
        }
        if (session == null) {
            session = engine.openTab(initialURL = StarterRoutes.HOME_URL)
        }
    }

    override fun onCleared() {
        reachability.stop()
        try {
            getApplication<Application>().unregisterComponentCallbacks(memoryBridge)
        } catch (_: Throwable) {
        }
        session = null
        engine.shutdownAsync {
            host.close()
        }
        super.onCleared()
    }
}

/**
 * Minimal Activity bootstrapping [FyreEngine], [FyreReachabilityMonitor],
 * [FyreMemoryPressureBridge], and [FyreView] against [StarterRoutes], preserving live tab/engine
 * sessions across configuration changes via [FyreStarterViewModel].
 */
class FyreStarterActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val viewModel = ViewModelProvider(
            this,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application),
        )[FyreStarterViewModel::class.java]

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LaunchedEffect(viewModel) {
                        viewModel.ensureStarted()
                    }

                    viewModel.session?.let { active ->
                        FyreView(
                            session = active,
                            modifier = Modifier.fillMaxSize(),
                            reachability = viewModel.reachability,
                            autoReloadOnReconnect = true,
                        )
                    }
                }
            }
        }
    }
}
