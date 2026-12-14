package dev.fyre.jetpack.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreReachabilityState
import kotlinx.coroutines.CoroutineDispatcher
import java.util.concurrent.CopyOnWriteArrayList

/** Primary active network interface reported by [FyreReachabilityMonitor]. */
enum class FyreNetworkInterfaceKind(val wireValue: String) {
    WIFI("wifi"),
    CELLULAR("cellular"),
    ETHERNET("wiredEthernet"),
    LOOPBACK("loopback"),
    OTHER("other"),
    NONE("none"),
}

/** Immutable point-in-time snapshot of device network reachability. */
data class FyreReachabilitySnapshot(
    val isConnected: Boolean,
    val isExpensive: Boolean = false,
    val isConstrained: Boolean = false,
    val interfaceKind: FyreNetworkInterfaceKind = FyreNetworkInterfaceKind.OTHER,
) {
    val effectiveInterfaceKind: FyreNetworkInterfaceKind
        get() = if (isConnected) interfaceKind else FyreNetworkInterfaceKind.NONE

    fun toBridgeState(): FyreReachabilityState = FyreReachabilityState(
        isConnected = isConnected,
        isExpensive = isExpensive,
        isConstrained = isConstrained,
        interfaceKind = effectiveInterfaceKind.wireValue,
    )

    companion object {
        val OFFLINE = FyreReachabilitySnapshot(
            isConnected = false,
            isExpensive = false,
            isConstrained = false,
            interfaceKind = FyreNetworkInterfaceKind.NONE,
        )

        fun connected(
            interfaceKind: FyreNetworkInterfaceKind = FyreNetworkInterfaceKind.WIFI,
            isExpensive: Boolean = false,
            isConstrained: Boolean = false,
        ): FyreReachabilitySnapshot = FyreReachabilitySnapshot(
            isConnected = true,
            isExpensive = isExpensive,
            isConstrained = isConstrained,
            interfaceKind = interfaceKind,
        )
    }
}

/** Injectable reachability transport allowing deterministic unit testing without system callbacks. */
interface FyreReachabilityProvider {
    fun start(onUpdate: (FyreReachabilitySnapshot) -> Unit)
    fun stop()
}

/**
 * Android [ConnectivityManager.NetworkCallback]-backed [FyreReachabilityProvider].
 * Requires only `android.permission.ACCESS_NETWORK_STATE` (standard non-sensitive permission).
 */
class AndroidConnectivityReachabilityProvider(
    context: Context,
) : FyreReachabilityProvider {
    private val appContext = context.applicationContext ?: context
    private val lock = Any()
    private var activeCallback: ConnectivityManager.NetworkCallback? = null

    override fun start(onUpdate: (FyreReachabilitySnapshot) -> Unit) {
        val manager = runCatching {
            appContext.getSystemService(ConnectivityManager::class.java)
        }.getOrNull() ?: return

        // Emit immediate initial snapshot
        val initialCaps = runCatching {
            manager.getNetworkCapabilities(manager.activeNetwork)
        }.getOrNull()
        onUpdate(snapshotFromCapabilities(initialCaps))

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = runCatching { manager.getNetworkCapabilities(network) }.getOrNull()
                onUpdate(snapshotFromCapabilities(caps ?: return))
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                onUpdate(snapshotFromCapabilities(networkCapabilities))
            }

            override fun onLost(network: Network) {
                val remaining = runCatching {
                    manager.getNetworkCapabilities(manager.activeNetwork)
                }.getOrNull()
                onUpdate(snapshotFromCapabilities(remaining))
            }

            override fun onUnavailable() {
                onUpdate(FyreReachabilitySnapshot.OFFLINE)
            }
        }

        val previous = synchronized(lock) {
            val prev = activeCallback
            activeCallback = callback
            prev
        }
        if (previous != null) {
            try {
                manager.unregisterNetworkCallback(previous)
            } catch (_: Throwable) {
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback)
        } catch (_: Throwable) {
        }
    }

    override fun stop() {
        val toUnregister = synchronized(lock) {
            val current = activeCallback
            activeCallback = null
            current
        } ?: return
        try {
            appContext.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(toUnregister)
        } catch (_: Throwable) {
        }
    }

    companion object {
        internal fun snapshotFromCapabilities(caps: NetworkCapabilities?): FyreReachabilitySnapshot {
            if (caps == null) return FyreReachabilitySnapshot.OFFLINE
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (!hasInternet) return FyreReachabilitySnapshot.OFFLINE
            val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val isConstrained = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED)
            val kind = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> FyreNetworkInterfaceKind.WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> FyreNetworkInterfaceKind.CELLULAR
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> FyreNetworkInterfaceKind.ETHERNET
                else -> FyreNetworkInterfaceKind.OTHER
            }
            return FyreReachabilitySnapshot(
                isConnected = true,
                isExpensive = isMetered,
                isConstrained = isConstrained,
                interfaceKind = kind,
            )
        }
    }
}

/**
 * Observable Compose SnapshotState-backed network reachability monitor driving offline banners,
 * `engine.setNetworkReachability(...)`, and automatic reconnection reload (`autoReloadOnReconnect`).
 */
class FyreReachabilityMonitor(
    private val provider: FyreReachabilityProvider,
    initialSnapshot: FyreReachabilitySnapshot = FyreReachabilitySnapshot.connected(FyreNetworkInterfaceKind.OTHER),
    startImmediately: Boolean = false,
    private val mainDispatcher: CoroutineDispatcher = resolveSafeMainDispatcher(),
) {
    private val lock = Any()
    private var latestProviderSnapshot: FyreReachabilitySnapshot = initialSnapshot
    private val reconnectListeners = CopyOnWriteArrayList<() -> Unit>()

    var isConnected: Boolean by mutableStateOf(initialSnapshot.isConnected)
        private set

    var isExpensive: Boolean by mutableStateOf(initialSnapshot.isExpensive)
        private set

    var isConstrained: Boolean by mutableStateOf(initialSnapshot.isConstrained)
        private set

    var interfaceKind: FyreNetworkInterfaceKind by mutableStateOf(initialSnapshot.effectiveInterfaceKind)
        private set

    var isMonitoring: Boolean by mutableStateOf(false)
        private set

    /** Monotonically incremented ONLY on `isConnected: false -> true` transitions. */
    var reconnectRevision: Long by mutableLongStateOf(0L)
        private set

    /** Optional callback invoked ONLY on `isConnected: false -> true` transitions. */
    var onReconnect: (() -> Unit)? = null

    /** Manual override for previews and deterministic testing. */
    var statusOverride: FyreReachabilitySnapshot? = null
        set(value) {
            field = value
            val effective = value ?: synchronized(lock) { latestProviderSnapshot }
            applyEffectiveSnapshot(effective)
        }

    init {
        if (startImmediately) {
            start()
        }
    }

    val currentSnapshot: FyreReachabilitySnapshot
        get() = FyreReachabilitySnapshot(
            isConnected = isConnected,
            isExpensive = isExpensive,
            isConstrained = isConstrained,
            interfaceKind = interfaceKind,
        )

    fun start() {
        val shouldStart = synchronized(lock) {
            if (isMonitoring) {
                false
            } else {
                isMonitoring = true
                true
            }
        }
        if (!shouldStart) return
        provider.start { snapshot ->
            val override = synchronized(lock) {
                latestProviderSnapshot = snapshot
                statusOverride
            }
            if (override == null) {
                applyEffectiveSnapshot(snapshot)
            }
        }
    }

    fun stop() {
        val shouldStop = synchronized(lock) {
            if (!isMonitoring) {
                false
            } else {
                isMonitoring = false
                true
            }
        }
        if (shouldStop) {
            provider.stop()
        }
    }

    fun addReconnectListener(listener: () -> Unit) {
        reconnectListeners.add(listener)
    }

    fun removeReconnectListener(listener: () -> Unit) {
        reconnectListeners.remove(listener)
    }

    private fun applyEffectiveSnapshot(snapshot: FyreReachabilitySnapshot) {
        dispatchInlineOrPost(mainDispatcher) {
            val wasConnected = isConnected
            isConnected = snapshot.isConnected
            isExpensive = snapshot.isExpensive
            isConstrained = snapshot.isConstrained
            interfaceKind = snapshot.effectiveInterfaceKind

            if (!wasConnected && snapshot.isConnected) {
                reconnectRevision += 1L
                onReconnect?.invoke()
                for (listener in reconnectListeners) {
                    try {
                        listener()
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    companion object {
        fun forContext(
            context: Context,
            startImmediately: Boolean = false,
            mainDispatcher: CoroutineDispatcher = resolveSafeMainDispatcher(),
        ): FyreReachabilityMonitor = FyreReachabilityMonitor(
            provider = AndroidConnectivityReachabilityProvider(context),
            startImmediately = startImmediately,
            mainDispatcher = mainDispatcher,
        )
    }
}

/**
 * Compact Material 3 offline indicator banner rendered when [reachability] reports offline.
 */
@Composable
fun FyreOfflineBannerView(
    reachability: FyreReachabilityMonitor,
    modifier: Modifier = Modifier,
    message: String = "You're offline — showing cached content",
    onRetry: (() -> Unit)? = null,
) {
    if (reachability.isConnected) return
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.WifiOff,
                contentDescription = "Offline",
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry) {
                    Text("Retry")
                }
            }
        }
    }
}
