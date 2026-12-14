package dev.fyre.showcase.wear

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModelProvider
import dev.fyre.showcase.ShowcaseRoute
import dev.fyre.showcase.ShowcaseViewModel
import dev.fyre.showcase.WearShowcaseRootView

/**
 * Standalone Wear OS Activity hosting the circular-safe dark OLED Fyre Jetpack Showcase.
 *
 * Accepts an optional `--es route /vss` Intent extra so `./scripts/run-showcase.sh watch --route /vss`
 * jumps directly into any showcase route; when omitted, launches onto the circular route picker.
 */
class WearMainActivity : ComponentActivity() {
    private var requestedRoute by mutableStateOf<ShowcaseRoute?>(null)
    private var routeRequestVersion by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedRoute = ShowcaseRoute.fromRouteArg(intent?.getStringExtra(EXTRA_ROUTE))
        val viewModel = ViewModelProvider(
            this,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application),
        )[ShowcaseViewModel::class.java]
        val retainedController = viewModel.controller(initialRoute = requestedRoute ?: ShowcaseRoute.COUNTER)

        setContent {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color.Black,
            ) {
                WearShowcaseRootView(
                    initialRoute = requestedRoute,
                    routeRequestVersion = routeRequestVersion,
                    controller = retainedController,
                    modifier = Modifier.fillMaxSize(),
                    manageLifecycle = false,
                )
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
