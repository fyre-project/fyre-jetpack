package dev.fyre.showcase.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import dev.fyre.showcase.ShowcaseRootView
import dev.fyre.showcase.ShowcaseRoute
import dev.fyre.showcase.ShowcaseViewModel

/**
 * Main Material 3 edge-to-edge Activity hosting the 16-screen Fyre Jetpack Showcase.
 *
 * Accepts an optional `--es route /vss` Intent extra so `./scripts/run-showcase.sh phone --route /vss`
 * jumps directly to any showcase route.
 */
class MainActivity : ComponentActivity() {
    private var requestedRoute by mutableStateOf(ShowcaseRoute.COUNTER)
    private var routeRequestVersion by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ShowcaseRoute.fromRouteArg(intent?.getStringExtra(EXTRA_ROUTE))?.let {
            requestedRoute = it
        }
        val viewModel = ViewModelProvider(
            this,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application),
        )[ShowcaseViewModel::class.java]
        val retainedController = viewModel.controller(initialRoute = requestedRoute)

        setContent {
            FyreShowcaseTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ShowcaseRootView(
                        initialRoute = requestedRoute,
                        routeRequestVersion = routeRequestVersion,
                        controller = retainedController,
                        manageLifecycle = false,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ShowcaseRoute.fromRouteArg(intent.getStringExtra(EXTRA_ROUTE))?.let {
            requestedRoute = it
            routeRequestVersion += 1
        }
    }

    companion object {
        const val EXTRA_ROUTE: String = "route"
    }
}

@Composable
private fun FyreShowcaseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
