package dev.fyre.showcase

import android.app.Application
import androidx.lifecycle.AndroidViewModel

/**
 * Configuration-change-surviving [AndroidViewModel] retaining the live [ShowcaseController]
 * (`FyreEngine`, `LocalVMLMockHost`, and active [dev.fyre.jetpack.core.FyreTabSession]s) across
 * screen rotations, fold/unfold posture transitions, and theme changes.
 *
 * Shuts down cleanly only when the Activity finishes (`onCleared`).
 */
class ShowcaseViewModel(application: Application) : AndroidViewModel(application) {
    private var controllerInstance: ShowcaseController? = null

    fun controller(initialRoute: ShowcaseRoute = ShowcaseRoute.COUNTER): ShowcaseController {
        controllerInstance?.let { return it }
        val created = ShowcaseController(
            initialRoute = initialRoute,
            appContext = getApplication<Application>().applicationContext,
        )
        controllerInstance = created
        return created
    }

    override fun onCleared() {
        val active = controllerInstance
        controllerInstance = null
        active?.shutdownAsync()
        super.onCleared()
    }
}
