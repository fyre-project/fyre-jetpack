package dev.fyre.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreNotificationsCapability
import java.util.concurrent.atomic.AtomicInteger

/**
 * Injectable transport client for [FyreNotificationProvider] enabling deterministic JVM unit tests
 * without requiring Robolectric or an Android Activity.
 */
interface FyreNotificationClient {
    suspend fun requestPermission(): Boolean
    suspend fun postNotification(notificationId: Int, title: String, body: String)
}

/**
 * Opt-in Android `NotificationManagerCompat` provider implementing [FyreNotificationsCapability]
 * for the Web Notification API (`Notification.requestPermission()` & `new Notification(...)`).
 *
 * Packaged in its own Gradle module (`:fyre-notifications`) so apps that do not post notifications
 * never depend on notification APIs or request `POST_NOTIFICATIONS`.
 */
class FyreNotificationProvider(
    private val client: FyreNotificationClient,
    override val capabilityID: String = FyreCapabilityID.NOTIFICATIONS,
) : FyreNotificationsCapability {

    private val idCounter = AtomicInteger(10_000)

    /** Creates an Android `NotificationManagerCompat`-backed notifications provider. */
    constructor(
        context: Context,
        channelId: String = DEFAULT_CHANNEL_ID,
        channelName: String = DEFAULT_CHANNEL_NAME,
        smallIconResId: Int = android.R.drawable.ic_dialog_info,
        capabilityID: String = FyreCapabilityID.NOTIFICATIONS,
        permissionRequester: (suspend () -> Boolean)? = null,
    ) : this(
        client = AndroidNotificationClient(
            appContext = context.applicationContext ?: context,
            channelId = channelId,
            channelName = channelName,
            smallIconResId = smallIconResId,
            permissionRequester = permissionRequester,
        ),
        capabilityID = capabilityID,
    )

    /** Creates a provider backed by injectable test lambdas (JVM-safe without Robolectric). */
    constructor(
        capabilityID: String = FyreCapabilityID.NOTIFICATIONS,
        onRequestPermission: suspend () -> Boolean = { true },
        onPost: suspend (title: String, body: String) -> Unit = { _, _ -> },
    ) : this(
        client = object : FyreNotificationClient {
            override suspend fun requestPermission(): Boolean = onRequestPermission()
            override suspend fun postNotification(notificationId: Int, title: String, body: String) {
                onPost(title, body)
            }
        },
        capabilityID = capabilityID,
    )

    override suspend fun requestPermission(): Boolean = try {
        client.requestPermission()
    } catch (_: Throwable) {
        false
    }

    override suspend fun post(title: String, body: String) {
        val trimmedTitle = title.trim()
        val trimmedBody = body.trim()
        if (trimmedTitle.isEmpty() && trimmedBody.isEmpty()) return
        try {
            client.postNotification(idCounter.incrementAndGet(), trimmedTitle, trimmedBody)
        } catch (_: Throwable) {
            // Gracefully ignore denied permission or OS scheduling failures.
        }
    }

    companion object {
        const val DEFAULT_CHANNEL_ID: String = "dev.fyre.notifications.default"
        const val DEFAULT_CHANNEL_NAME: String = "Fyre Notifications"
    }
}

private class AndroidNotificationClient(
    private val appContext: Context,
    private val channelId: String,
    private val channelName: String,
    private val smallIconResId: Int,
    private val permissionRequester: (suspend () -> Boolean)?,
) : FyreNotificationClient {

    override suspend fun requestPermission(): Boolean {
        if (hasNotificationPermission()) return true
        val requester = permissionRequester ?: return false
        return requester()
    }

    @SuppressLint("MissingPermission")
    override suspend fun postNotification(notificationId: Int, title: String, body: String) {
        if (!hasNotificationPermission()) return
        ensureChannel()
        val notification = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(smallIconResId)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(appContext).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently.
        }
    }

    private fun hasNotificationPermission(): Boolean {
        if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled()) {
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val status = ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS)
            return status == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(channelId) == null) {
                val channel = NotificationChannel(
                    channelId,
                    channelName,
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
                manager.createNotificationChannel(channel)
            }
        }
    }
}
