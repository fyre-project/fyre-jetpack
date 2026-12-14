package dev.fyre.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreGeolocationCapability
import dev.fyre.bridge.FyreGeolocationCoordinates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Opt-in Android `LocationManager` provider implementing [FyreGeolocationCapability] for
 * `navigator.geolocation`.
 *
 * Packaged in its own Gradle module (`:fyre-location`) so apps that do not require geolocation
 * never link location APIs or request location permissions.
 */
class FyreLocationProvider private constructor(
    override val capabilityID: String,
    val timeoutMs: Long,
    private val appContext: Context?,
    private val customRequestHandler: (suspend () -> FyreGeolocationCoordinates?)?,
) : FyreGeolocationCapability {

    /** Creates an Android `LocationManager`-backed geolocation provider. */
    constructor(
        context: Context,
        capabilityID: String = FyreCapabilityID.GEOLOCATION,
        timeoutMs: Long = 15_000L,
    ) : this(
        capabilityID = capabilityID,
        timeoutMs = timeoutMs.coerceAtLeast(100L),
        appContext = context.applicationContext ?: context,
        customRequestHandler = null,
    )

    /**
     * Creates a provider backed by an injectable suspend handler so unit tests run
     * deterministically on the JVM without Android permissions or Robolectric.
     */
    constructor(
        capabilityID: String = FyreCapabilityID.GEOLOCATION,
        timeoutMs: Long = 15_000L,
        requestPosition: suspend () -> FyreGeolocationCoordinates?,
    ) : this(
        capabilityID = capabilityID,
        timeoutMs = timeoutMs.coerceAtLeast(100L),
        appContext = null,
        customRequestHandler = requestPosition,
    )

    override suspend fun requestCurrentPosition(): FyreGeolocationCoordinates? {
        val custom = customRequestHandler
        if (custom != null) {
            return withTimeoutOrNull(timeoutMs) { custom() }
        }
        val ctx = appContext ?: return null
        if (!hasLocationPermission(ctx)) return null
        val manager = ctx.getSystemService(LocationManager::class.java) ?: return null
        val provider = selectBestProvider(manager) ?: return null
        return withTimeoutOrNull(timeoutMs) {
            fetchLocationFromManager(manager, provider)
        }
    }

    private fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        if (fine == PackageManager.PERMISSION_GRANTED) return true
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return coarse == PackageManager.PERMISSION_GRANTED
    }

    private fun selectBestProvider(manager: LocationManager): String? {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        for (provider in candidates) {
            val enabled = runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
            if (enabled) return provider
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchLocationFromManager(
        manager: LocationManager,
        provider: String,
    ): FyreGeolocationCoordinates? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return suspendCancellableCoroutine { cont ->
                val finished = AtomicBoolean(false)
                val signal = CancellationSignal()
                cont.invokeOnCancellation {
                    finished.set(true)
                    signal.cancel()
                }
                val directExecutor = Executor { runnable -> runnable.run() }
                try {
                    manager.getCurrentLocation(provider, signal, directExecutor) { location ->
                        if (finished.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(location?.let(::toCoordinates))
                        }
                    }
                } catch (_: SecurityException) {
                    if (finished.compareAndSet(false, true) && cont.isActive) cont.resume(null)
                } catch (_: Throwable) {
                    if (finished.compareAndSet(false, true) && cont.isActive) cont.resume(null)
                }
            }
        }
        return withContext(Dispatchers.IO) {
            try {
                manager.getLastKnownLocation(provider)?.let(::toCoordinates)
            } catch (_: SecurityException) {
                null
            } catch (_: Throwable) {
                null
            }
        }
    }

    companion object {
        internal fun toCoordinates(location: Location): FyreGeolocationCoordinates =
            FyreGeolocationCoordinates(
                latitude = location.latitude,
                longitude = location.longitude,
                accuracy = if (location.hasAccuracy()) maxOf(0.0, location.accuracy.toDouble()) else 0.0,
                altitude = if (location.hasAltitude()) location.altitude else null,
                altitudeAccuracy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasVerticalAccuracy()) {
                    location.verticalAccuracyMeters.toDouble()
                } else {
                    null
                },
                heading = if (location.hasBearing()) location.bearing.toDouble() else null,
                speed = if (location.hasSpeed()) location.speed.toDouble() else null,
            )
    }
}
