package dev.fyre.jetpack.capabilities

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.core.content.ContextCompat
import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreClipboardCapability
import dev.fyre.bridge.FyreFilePickerCapability
import dev.fyre.bridge.FyreHapticsCapability
import dev.fyre.bridge.FyreShareCapability
import dev.fyre.jetpack.core.FyreUrlContext
import dev.fyre.jetpack.core.SafeAttributes
import dev.fyre.jetpack.core.dispatchInlineOrPost
import dev.fyre.jetpack.core.resolveSafeMainDispatcher
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

// =========================================================================
// 1. Built-In Clipboard Capability
// =========================================================================

/**
 * Built-in Android [FyreClipboardCapability] backed by [ClipboardManager], with optional
 * injectable lambdas for deterministic JVM/Robolectric testing without touching the host clipboard.
 */
class AndroidClipboardCapability private constructor(
    override val capabilityID: String,
    private val appContext: Context?,
    private val mainDispatcher: CoroutineDispatcher,
    private val customRead: (suspend () -> String?)?,
    private val customWrite: (suspend (String) -> Boolean)?,
) : FyreClipboardCapability {

    constructor(
        context: Context? = null,
        capabilityID: String = FyreCapabilityID.CLIPBOARD,
        mainDispatcher: CoroutineDispatcher = resolveSafeMainDispatcher(),
    ) : this(
        capabilityID = capabilityID,
        appContext = context?.applicationContext ?: context,
        mainDispatcher = mainDispatcher,
        customRead = null,
        customWrite = null,
    )

    constructor(
        capabilityID: String = FyreCapabilityID.CLIPBOARD,
        read: suspend () -> String?,
        write: suspend (String) -> Boolean,
    ) : this(
        capabilityID = capabilityID,
        appContext = null,
        mainDispatcher = resolveSafeMainDispatcher(),
        customRead = read,
        customWrite = write,
    )

    override suspend fun readString(): String? {
        customRead?.let { return it() }
        val ctx = appContext ?: return null
        return withContext(mainDispatcher) {
            runCatching {
                val manager = ctx.getSystemService(ClipboardManager::class.java) ?: return@withContext null
                val clip = manager.primaryClip ?: return@withContext null
                if (clip.itemCount <= 0) return@withContext null
                clip.getItemAt(0)?.coerceToText(ctx)?.toString()
            }.getOrNull()
        }
    }

    override suspend fun writeString(value: String): Boolean {
        customWrite?.let { return it(value) }
        val ctx = appContext ?: return false
        return withContext(mainDispatcher) {
            runCatching {
                val manager = ctx.getSystemService(ClipboardManager::class.java) ?: return@withContext false
                manager.setPrimaryClip(ClipData.newPlainText("Fyre", value))
                true
            }.getOrDefault(false)
        }
    }
}

// =========================================================================
// 2. Built-In File Picker Coordinator & Capability (ActivityResultContracts.OpenDocument)
// =========================================================================

/** Pending document-picker request queued for `ActivityResultContracts.OpenDocument(s)` in `FyreView`. */
data class FyreFilePickerRequest(
    val id: String = UUID.randomUUID().toString(),
    val mimeTypes: List<String> = listOf("*/*"),
    val allowsMultipleSelection: Boolean = false,
)

/**
 * FIFO coordinator connecting [AndroidFilePickerCapability] to Jetpack Compose's
 * `rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument / OpenMultipleDocuments)`
 * inside [dev.fyre.jetpack.core.FyreView], with deterministic cancellation and shutdown teardown.
 */
class AndroidFilePickerCoordinator(
    private val mainDispatcher: CoroutineDispatcher = resolveSafeMainDispatcher(),
) {
    private data class QueuedEntry(
        val request: FyreFilePickerRequest,
        val continuation: CancellableContinuation<List<String>>,
    )

    private val lock = Any()
    private var activeRequestInternal: FyreFilePickerRequest? = null
    private var activeContinuation: CancellableContinuation<List<String>>? = null
    private val pendingQueue = ArrayDeque<QueuedEntry>()
    private var isInvalidated: Boolean = false

    /** Observable request currently presented to the user, or `null` when idle. */
    var activeRequest: FyreFilePickerRequest? by mutableStateOf(null)
        private set

    val pendingCount: Int
        get() = synchronized(lock) { pendingQueue.size }

    suspend fun pickFiles(accept: List<String>, multiple: Boolean): List<String> {
        val mimes = resolveMimeTypes(accept)
        val request = FyreFilePickerRequest(
            mimeTypes = mimes,
            allowsMultipleSelection = multiple,
        )
        return suspendCancellableCoroutine { cont ->
            var shouldPublish = false
            val rejected = synchronized(lock) {
                if (isInvalidated) {
                    true
                } else {
                    if (activeRequestInternal == null) {
                        activeRequestInternal = request
                        activeContinuation = cont
                        shouldPublish = true
                    } else {
                        pendingQueue.addLast(QueuedEntry(request, cont))
                    }
                    false
                }
            }
            if (rejected) {
                if (cont.isActive) cont.resume(emptyList())
                return@suspendCancellableCoroutine
            }
            if (shouldPublish) {
                publishActiveRequest()
            }
            cont.invokeOnCancellation {
                cancelRequest(request.id)
            }
        }
    }

    /** Completes [requestId] with selected content URI strings and promotes the next queued request. */
    fun completeRequest(requestId: String, uriStrings: List<String>) {
        var changed = false
        val contToResume: CancellableContinuation<List<String>>? = synchronized(lock) {
            if (activeRequestInternal?.id != requestId) return
            val cont = activeContinuation
            activeRequestInternal = null
            activeContinuation = null
            promoteNextLocked()
            changed = true
            cont
        }
        if (changed) {
            publishActiveRequest()
        }
        if (contToResume != null && contToResume.isActive) {
            contToResume.resume(uriStrings)
        }
    }

    /** Cancels an active or queued request cleanly with `emptyList()`. */
    fun cancelRequest(requestId: String) {
        var changed = false
        val contToResume: CancellableContinuation<List<String>>? = synchronized(lock) {
            if (activeRequestInternal?.id == requestId) {
                val cont = activeContinuation
                activeRequestInternal = null
                activeContinuation = null
                promoteNextLocked()
                changed = true
                cont
            } else {
                val iter = pendingQueue.iterator()
                var found: CancellableContinuation<List<String>>? = null
                while (iter.hasNext()) {
                    val entry = iter.next()
                    if (entry.request.id == requestId) {
                        found = entry.continuation
                        iter.remove()
                        break
                    }
                }
                found
            }
        }
        if (changed) {
            publishActiveRequest()
        }
        if (contToResume != null && contToResume.isActive) {
            contToResume.resume(emptyList())
        }
    }

    /** Cancels all active and queued requests cleanly (called on engine shutdown). */
    fun cancelAll() {
        val toResume = mutableListOf<CancellableContinuation<List<String>>>()
        synchronized(lock) {
            isInvalidated = true
            activeContinuation?.let(toResume::add)
            activeRequestInternal = null
            activeContinuation = null
            while (pendingQueue.isNotEmpty()) {
                toResume.add(pendingQueue.removeFirst().continuation)
            }
        }
        publishActiveRequest()
        for (cont in toResume) {
            if (cont.isActive) cont.resume(emptyList())
        }
    }

    private fun promoteNextLocked() {
        while (pendingQueue.isNotEmpty()) {
            val next = pendingQueue.removeFirst()
            if (next.continuation.isActive) {
                activeRequestInternal = next.request
                activeContinuation = next.continuation
                return
            }
        }
    }

    private fun publishActiveRequest() {
        dispatchInlineOrPost(mainDispatcher) {
            val snapshot = synchronized(lock) { activeRequestInternal }
            if (activeRequest != snapshot) {
                activeRequest = snapshot
            }
        }
    }

    companion object {
        /**
         * Parses HTML `accept` tokens (`"image/png"`, `".pdf"`, `"text/plain"`, wildcards, comma-separated)
         * into Android MIME type filters suitable for `ActivityResultContracts.OpenDocument`.
         */
        fun resolveMimeTypes(accept: List<String>): List<String> {
            val resolved = LinkedHashSet<String>()
            for (raw in accept) {
                for (piece in raw.split(',')) {
                    val token = piece.trim().lowercase()
                    if (token.isEmpty()) continue
                    when {
                        token == "*" || token == "*/*" -> resolved.add("*/*")
                        token.contains('/') -> resolved.add(token)
                        token.startsWith(".") -> {
                            val ext = token.drop(1)
                            val mime = extensionToMimeType(ext)
                            if (mime != null) resolved.add(mime)
                        }

                        else -> {
                            val mime = extensionToMimeType(token)
                            if (mime != null) resolved.add(mime)
                        }
                    }
                }
            }
            return if (resolved.isEmpty()) listOf("*/*") else resolved.toList()
        }

        private fun extensionToMimeType(ext: String): String? {
            if (ext.isEmpty()) return null
            val platformMime = runCatching {
                MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)
            }.getOrNull()
            if (!platformMime.isNullOrBlank()) return platformMime
            return when (ext) {
                "pdf" -> "application/pdf"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "svg" -> "image/svg+xml"
                "txt" -> "text/plain"
                "json" -> "application/json"
                "csv" -> "text/csv"
                "zip" -> "application/zip"
                "mp4" -> "video/mp4"
                "mp3" -> "audio/mpeg"
                else -> null
            }
        }
    }
}

/**
 * Built-in Android [FyreFilePickerCapability] delegating to [AndroidFilePickerCoordinator]
 * or an injectable test override lambda.
 */
class AndroidFilePickerCapability private constructor(
    override val capabilityID: String,
    val coordinator: AndroidFilePickerCoordinator,
    private val customPick: (suspend (accept: List<String>, multiple: Boolean) -> List<String>)?,
) : FyreFilePickerCapability {

    constructor(
        coordinator: AndroidFilePickerCoordinator = AndroidFilePickerCoordinator(),
        capabilityID: String = FyreCapabilityID.FILE_PICKER,
    ) : this(
        capabilityID = capabilityID,
        coordinator = coordinator,
        customPick = null,
    )

    constructor(
        capabilityID: String = FyreCapabilityID.FILE_PICKER,
        pick: suspend (accept: List<String>, multiple: Boolean) -> List<String>,
    ) : this(
        capabilityID = capabilityID,
        coordinator = AndroidFilePickerCoordinator(),
        customPick = pick,
    )

    override suspend fun pickFiles(accept: List<String>, multiple: Boolean): List<String> {
        customPick?.let { return it(accept, multiple) }
        return coordinator.pickFiles(accept = accept, multiple = multiple)
    }
}

// =========================================================================
// 3. Built-In Share Capability (Intent.ACTION_SEND)
// =========================================================================

/**
 * Built-in Android [FyreShareCapability] launching `Intent.ACTION_SEND` chooser sheets,
 * with injectable test override support.
 */
class AndroidShareCapability private constructor(
    override val capabilityID: String,
    private val appContext: Context?,
    private val customShare: (suspend (title: String?, text: String?, url: String?) -> Boolean)?,
) : FyreShareCapability {

    constructor(
        context: Context? = null,
        capabilityID: String = FyreCapabilityID.SHARE,
    ) : this(
        capabilityID = capabilityID,
        appContext = context?.applicationContext ?: context,
        customShare = null,
    )

    constructor(
        capabilityID: String = FyreCapabilityID.SHARE,
        share: suspend (title: String?, text: String?, url: String?) -> Boolean,
    ) : this(
        capabilityID = capabilityID,
        appContext = null,
        customShare = share,
    )

    override suspend fun share(title: String?, text: String?, url: String?): Boolean {
        val safeUrl = if (!url.isNullOrBlank()) {
            SafeAttributes.sanitizeUrl(
                raw = url,
                context = FyreUrlContext.SHARE,
                emitDiagnostic = true,
                attributeName = "url",
            ) ?: return false
        } else {
            null
        }
        val payload = buildSharePayload(title = title, text = text, url = safeUrl)
        if (payload.isBlank()) return false
        customShare?.let { return it(title, text, safeUrl) }
        val ctx = appContext ?: return false
        return runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, payload)
                title?.takeIf { it.isNotBlank() }?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
            }
            val chooser = Intent.createChooser(sendIntent, title?.takeIf { it.isNotBlank() } ?: "Share").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    companion object {
        internal fun buildSharePayload(title: String?, text: String?, url: String?): String =
            listOfNotNull(
                text?.trim()?.takeIf { it.isNotEmpty() },
                url?.trim()?.takeIf { it.isNotEmpty() },
            ).ifEmpty {
                listOfNotNull(title?.trim()?.takeIf { it.isNotEmpty() })
            }.joinToString("\n")
    }
}

// =========================================================================
// 4. Built-In Haptics Capability (Compose HapticFeedback + VibratorManager)
// =========================================================================

/** Normalized haptic feedback kinds matching Fyre cross-platform haptic tokens. */
enum class FyreHapticKind(val wireValue: String) {
    LIGHT("light"),
    MEDIUM("medium"),
    HEAVY("heavy"),
    SOFT("soft"),
    RIGID("rigid"),
    SUCCESS("success"),
    WARNING("warning"),
    ERROR("error"),
    SELECTION("selection");

    companion object {
        fun parse(raw: String): FyreHapticKind = when (raw.trim().lowercase()) {
            "light", "impact.light" -> LIGHT
            "heavy", "impact.heavy" -> HEAVY
            "soft", "impact.soft" -> SOFT
            "rigid", "impact.rigid" -> RIGID
            "success", "notification.success" -> SUCCESS
            "warning", "notification.warning" -> WARNING
            "error", "failure", "notification.error" -> ERROR
            "selection", "select", "click" -> SELECTION
            else -> MEDIUM
        }
    }
}

/**
 * Built-in Android [FyreHapticsCapability] backed by Compose [HapticFeedback] (zero permissions)
 * with optional [VibratorManager] / [Vibrator] fallback when `VIBRATE` permission is already
 * granted by the host app, plus injectable test override support.
 */
class AndroidHapticsCapability private constructor(
    override val capabilityID: String,
    private val appContext: Context?,
    private val mainDispatcher: CoroutineDispatcher,
    private val customPerform: (suspend (FyreHapticKind) -> Unit)?,
) : FyreHapticsCapability {

    private val composeHapticRef = AtomicReference<HapticFeedback?>(null)

    constructor(
        context: Context? = null,
        capabilityID: String = FyreCapabilityID.HAPTICS,
        mainDispatcher: CoroutineDispatcher = resolveSafeMainDispatcher(),
    ) : this(
        capabilityID = capabilityID,
        appContext = context?.applicationContext ?: context,
        mainDispatcher = mainDispatcher,
        customPerform = null,
    )

    constructor(
        capabilityID: String = FyreCapabilityID.HAPTICS,
        perform: suspend (FyreHapticKind) -> Unit,
    ) : this(
        capabilityID = capabilityID,
        appContext = null,
        mainDispatcher = resolveSafeMainDispatcher(),
        customPerform = perform,
    )

    /** Attaches the active Compose [HapticFeedback] performer (automatically wired by `FyreView`). */
    fun attachComposeHapticFeedback(hapticFeedback: HapticFeedback?) {
        composeHapticRef.set(hapticFeedback)
    }

    override suspend fun trigger(kind: String) {
        val parsed = FyreHapticKind.parse(kind)
        customPerform?.let {
            it(parsed)
            return
        }
        composeHapticRef.get()?.let { feedback ->
            val type = when (parsed) {
                FyreHapticKind.HEAVY, FyreHapticKind.RIGID, FyreHapticKind.ERROR, FyreHapticKind.WARNING ->
                    HapticFeedbackType.LongPress
                else -> HapticFeedbackType.TextHandleMove
            }
            withContext(mainDispatcher) {
                try {
                    feedback.performHapticFeedback(type)
                } catch (_: Throwable) {
                }
            }
            return
        }
        performVibratorFallback(parsed)
    }

    private fun performVibratorFallback(kind: FyreHapticKind) {
        val ctx = appContext ?: return
        val hasVibratePerm = runCatching {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.VIBRATE) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!hasVibratePerm) return

        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                ctx.getSystemService(Vibrator::class.java)
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            val effect = when (kind) {
                FyreHapticKind.LIGHT, FyreHapticKind.SOFT, FyreHapticKind.SELECTION ->
                    VibrationEffect.createOneShot(12L, 80)
                FyreHapticKind.MEDIUM, FyreHapticKind.SUCCESS ->
                    VibrationEffect.createOneShot(20L, VibrationEffect.DEFAULT_AMPLITUDE)
                FyreHapticKind.HEAVY, FyreHapticKind.RIGID, FyreHapticKind.WARNING, FyreHapticKind.ERROR ->
                    VibrationEffect.createOneShot(35L, 220)
            }
            vibrator.vibrate(effect)
        } catch (_: Throwable) {
        }
    }
}
