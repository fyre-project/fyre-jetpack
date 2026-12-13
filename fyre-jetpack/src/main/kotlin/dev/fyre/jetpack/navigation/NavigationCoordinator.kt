package dev.fyre.jetpack.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationKind
import dev.fyre.bridge.FyrePresentationHint
import dev.fyre.jetpack.core.FyreDiagnosticCategory
import dev.fyre.jetpack.core.FyreDiagnosticCode
import dev.fyre.jetpack.core.FyreDiagnosticSeverity
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreNodeSnapshot
import java.util.concurrent.atomic.AtomicLong

/**
 * Synchronizes native Jetpack Compose navigation state (back-stack path, modal bottom sheets,
 * and full-screen covers) with engine-driven [FyreNavigationEvent] transitions and caches a
 * bounded 16-entry LRU of frozen [FyreNodeSnapshot]s for smooth back-stack previews.
 */
class NavigationCoordinator(
    maxSnapshots: Int = DEFAULT_MAX_SNAPSHOTS,
) {
    /** Single entry in the native navigation hierarchy. Equality uses stable [id] only. */
    class StackEntry(
        val id: String,
        val entryIndex: Int,
        val url: String,
        val title: String? = null,
        val presentationHint: FyrePresentationHint? = null,
    ) {
        fun copy(
            entryIndex: Int = this.entryIndex,
            url: String = this.url,
            title: String? = this.title,
            presentationHint: FyrePresentationHint? = this.presentationHint,
        ): StackEntry = StackEntry(
            id = id,
            entryIndex = entryIndex,
            url = url,
            title = title,
            presentationHint = presentationHint,
        )

        override fun equals(other: Any?): Boolean = other is StackEntry && id == other.id
        override fun hashCode(): Int = id.hashCode()
        override fun toString(): String = "StackEntry(id=$id, idx=$entryIndex, url=$url, hint=$presentationHint)"
    }

    private val snapshotLock = Any()
    private val snapshotsByKey = LinkedHashMap<String, FyreNodeSnapshot>(maxSnapshots, 0.75f, true)
    private val syntheticKeyCounter = AtomicLong(0L)

    private var isApplyingEngineNavigation: Boolean = false
    private var lastUserPoppedEntryKey: String? = null
    private var pendingUserPopTargetIndex: Int? = null
    private var pendingUserPopFromIndex: Int? = null

    var maxSnapshots: Int = maxSnapshots.coerceAtLeast(0)
        set(value) {
            field = value.coerceAtLeast(0)
            trimSnapshotsToLimit()
        }

    var rootEntry: StackEntry? by mutableStateOf(null)
        private set

    var path: List<StackEntry> by mutableStateOf(emptyList())
        private set

    var activeSheet: StackEntry? by mutableStateOf(null)
        private set

    var activeFullScreenCover: StackEntry? by mutableStateOf(null)
        private set

    var currentEntryIndex: Int by mutableIntStateOf(0)
        private set

    var activeCommittedEntryKey: String? by mutableStateOf(null)
        private set

    var snapshotCount: Int by mutableIntStateOf(0)
        private set

    /** Callback invoked when an external URL should be opened outside the engine. */
    var onOpenExternalURL: ((String) -> Unit)? = null

    /** Callback invoked when `window.open(...)` requests a new window/tab. */
    var onWindowOpen: ((String) -> Unit)? = null

    /** Callback invoked when the user pops `popCount` entries interactively (e.g. Back gesture). */
    var onUserPop: ((Int) -> Unit)? = null

    /** Callback invoked when the user interactively dismisses the active sheet. */
    var onUserDismissSheet: (() -> Unit)? = null

    /** Callback invoked when the user interactively dismisses the active full-screen cover. */
    var onUserDismissFullScreenCover: (() -> Unit)? = null

    /** Entry key currently active at the top of the visual hierarchy. */
    val activeEntryKey: String?
        get() = activeFullScreenCover?.id ?: activeSheet?.id ?: path.lastOrNull()?.id ?: rootEntry?.id

    /** Processes an engine navigation event, capturing a frozen snapshot of [currentRoot] first. */
    fun handleNavigationEvent(event: FyreNavigationEvent, currentRoot: FyreNode?) {
        val shouldCapture = maxSnapshots > 0 &&
            event.kind != FyreNavigationKind.SAME_DOCUMENT_REPLACE &&
            event.presentationHint != FyrePresentationHint.REPLACE &&
            event.presentationHint != FyrePresentationHint.POP_TO_ROOT
        val snapshot = if (shouldCapture) currentRoot?.frozenSnapshot() else null
        handleNavigationEvent(event = event, outgoingSnapshot = snapshot, outgoingEntryKey = null)
    }

    /** Processes an engine navigation event with an optional pre-captured outgoing snapshot. */
    fun handleNavigationEvent(
        event: FyreNavigationEvent,
        outgoingSnapshot: FyreNodeSnapshot?,
        outgoingEntryKey: String? = null,
    ) {
        isApplyingEngineNavigation = true
        try {
            val resolvedEntryKey = resolveEntryKey(event)
            val resolvedOutgoingKey = outgoingEntryKey
                ?: lastUserPoppedEntryKey
                ?: activeCommittedEntryKey
                ?: activeEntryKey
            lastUserPoppedEntryKey = null

            val shouldStoreOutgoing = event.kind != FyreNavigationKind.SAME_DOCUMENT_REPLACE &&
                event.presentationHint != FyrePresentationHint.REPLACE &&
                event.presentationHint != FyrePresentationHint.POP_TO_ROOT

            if (shouldStoreOutgoing && outgoingSnapshot != null && resolvedOutgoingKey != null && resolvedOutgoingKey != resolvedEntryKey) {
                storeSnapshot(outgoingSnapshot, resolvedOutgoingKey)
            } else if ((event.kind == FyreNavigationKind.SAME_DOCUMENT_REPLACE || event.presentationHint == FyrePresentationHint.REPLACE) &&
                resolvedOutgoingKey != null &&
                resolvedOutgoingKey != resolvedEntryKey
            ) {
                evictSnapshot(resolvedOutgoingKey)
            }

            val entry = StackEntry(
                id = resolvedEntryKey,
                entryIndex = event.entryIndex,
                url = event.url,
                title = event.title,
                presentationHint = event.presentationHint,
            )

            // Suppress intermediate steps during a multi-step interactive user pop.
            val targetIdx = pendingUserPopTargetIndex
            if (targetIdx != null) {
                val fromIdx = pendingUserPopFromIndex
                val isIntermediateStep = (event.kind == FyreNavigationKind.SAME_DOCUMENT_TRAVERSE || event.kind == FyreNavigationKind.COMMITTED) &&
                    entry.presentationHint == null &&
                    entry.entryIndex > targetIdx &&
                    fromIdx != null &&
                    entry.entryIndex < fromIdx
                if (isIntermediateStep) {
                    activeCommittedEntryKey = resolvedEntryKey
                    return
                }
                if (entry.entryIndex <= targetIdx ||
                    event.kind == FyreNavigationKind.SAME_DOCUMENT_PUSH ||
                    event.kind == FyreNavigationKind.SAME_DOCUMENT_REPLACE ||
                    entry.presentationHint != null ||
                    (fromIdx != null && entry.entryIndex >= fromIdx)
                ) {
                    pendingUserPopTargetIndex = null
                    pendingUserPopFromIndex = null
                }
            }

            when (event.kind) {
                FyreNavigationKind.COMMITTED -> applyCommittedOrPush(entry, allowTraversal = true)
                FyreNavigationKind.SAME_DOCUMENT_PUSH -> applyCommittedOrPush(entry, allowTraversal = false)
                FyreNavigationKind.SAME_DOCUMENT_REPLACE -> applyReplace(entry)
                FyreNavigationKind.SAME_DOCUMENT_TRAVERSE -> applyTraverse(entry)
            }

            if (entry.presentationHint == FyrePresentationHint.POP_TO_ROOT) {
                evictUnreachableSnapshots(keeping = listOfNotNull(rootEntry?.id).toSet())
            }

            currentEntryIndex = event.entryIndex
            activeCommittedEntryKey = resolvedEntryKey
        } finally {
            isApplyingEngineNavigation = false
        }
    }

    // =========================================================================
    // User-Driven Navigation & Modal Dismissal
    // =========================================================================

    fun handleUserPop(count: Int = 1) {
        if (isApplyingEngineNavigation || count <= 0) return
        if (path.isEmpty()) return
        val clamped = count.coerceAtMost(path.size)
        val poppedFromIndex = path.lastOrNull()?.entryIndex ?: currentEntryIndex
        lastUserPoppedEntryKey = path.lastOrNull()?.id
        val remaining = path.dropLast(clamped)
        path = remaining
        val nextIndex = remaining.lastOrNull()?.entryIndex ?: rootEntry?.entryIndex ?: maxOf(0, currentEntryIndex - clamped)
        currentEntryIndex = nextIndex
        val historySteps = maxOf(clamped, poppedFromIndex - nextIndex)
        pendingUserPopTargetIndex = nextIndex
        pendingUserPopFromIndex = poppedFromIndex
        onUserPop?.invoke(historySteps)
    }

    fun handleUserDismissSheet() {
        if (isApplyingEngineNavigation) return
        val dismissed = activeSheet ?: return
        var poppedFromIndex = dismissed.entryIndex
        val nestedCover = activeFullScreenCover
        if (nestedCover != null && nestedCover.entryIndex >= dismissed.entryIndex) {
            poppedFromIndex = maxOf(poppedFromIndex, nestedCover.entryIndex)
            lastUserPoppedEntryKey = nestedCover.id
            activeFullScreenCover = null
        } else {
            lastUserPoppedEntryKey = dismissed.id
        }
        activeSheet = null
        val nextIndex = activeFullScreenCover?.entryIndex
            ?: path.lastOrNull()?.entryIndex
            ?: rootEntry?.entryIndex
            ?: maxOf(0, poppedFromIndex - 1)
        currentEntryIndex = nextIndex
        val historySteps = maxOf(1, poppedFromIndex - nextIndex)
        pendingUserPopTargetIndex = nextIndex
        pendingUserPopFromIndex = poppedFromIndex
        if (historySteps > 1 && onUserPop != null) {
            onUserPop?.invoke(historySteps)
        } else {
            onUserDismissSheet?.invoke()
        }
    }

    fun handleUserDismissFullScreenCover() {
        if (isApplyingEngineNavigation) return
        val dismissed = activeFullScreenCover ?: return
        lastUserPoppedEntryKey = dismissed.id
        activeFullScreenCover = null
        val nextIndex = activeSheet?.entryIndex
            ?: path.lastOrNull()?.entryIndex
            ?: rootEntry?.entryIndex
            ?: maxOf(0, dismissed.entryIndex - 1)
        currentEntryIndex = nextIndex
        val historySteps = maxOf(1, dismissed.entryIndex - nextIndex)
        pendingUserPopTargetIndex = nextIndex
        pendingUserPopFromIndex = dismissed.entryIndex
        if (historySteps > 1 && onUserPop != null) {
            onUserPop?.invoke(historySteps)
        } else {
            onUserDismissFullScreenCover?.invoke()
        }
    }

    // =========================================================================
    // Diagnostics Watchdog Helpers (FYRE-NAV-001 / FYRE-NAV-002)
    // =========================================================================

    /** Emits `FYRE-NAV-001` when a requested modal sheet or full-screen cover fails to mount. */
    fun reportModalPresentationStall(entry: StackEntry, modalKind: String) {
        FyreDiagnostics.emit(
            severity = FyreDiagnosticSeverity.ERROR,
            category = FyreDiagnosticCategory.NAVIGATION,
            code = FyreDiagnosticCode.NAVIGATION_MODAL_STALL,
            message = "Requested $modalKind '${entry.url}' failed to present.",
            hint = "Ensure FyreView is hosted in a visible Activity window without conflicting modal overlays.",
        )
    }

    /** Emits `FYRE-NAV-002` when a popped destination remains unexpectedly mounted after pop/popToRoot. */
    fun reportStackDesync(entry: StackEntry) {
        FyreDiagnostics.emit(
            severity = FyreDiagnosticSeverity.ERROR,
            category = FyreDiagnosticCategory.NAVIGATION,
            code = FyreDiagnosticCode.NAVIGATION_STACK_DESYNC,
            message = "Navigation destination '${entry.url}' remained mounted after pop/popToRoot (path size = ${path.size}).",
            hint = "Avoid nesting conflicting Compose NavHosts around FyreView.",
        )
    }

    // =========================================================================
    // Bounded 16-Entry LRU Snapshot Cache
    // =========================================================================

    fun snapshot(forKey: String): FyreNodeSnapshot? = synchronized(snapshotLock) {
        snapshotsByKey[forKey]
    }

    fun storeSnapshot(snapshot: FyreNodeSnapshot, key: String) {
        if (maxSnapshots <= 0) return
        synchronized(snapshotLock) {
            snapshotsByKey[key] = snapshot
            trimSnapshotsLocked()
            snapshotCount = snapshotsByKey.size
        }
    }

    fun evictSnapshot(key: String) {
        synchronized(snapshotLock) {
            if (snapshotsByKey.remove(key) != null) {
                snapshotCount = snapshotsByKey.size
            }
        }
    }

    fun clearSnapshots() {
        synchronized(snapshotLock) {
            snapshotsByKey.clear()
            snapshotCount = 0
        }
    }

    fun reset() {
        isApplyingEngineNavigation = true
        try {
            rootEntry = null
            path = emptyList()
            activeSheet = null
            activeFullScreenCover = null
            currentEntryIndex = 0
            activeCommittedEntryKey = null
            pendingUserPopTargetIndex = null
            pendingUserPopFromIndex = null
            lastUserPoppedEntryKey = null
            clearSnapshots()
        } finally {
            isApplyingEngineNavigation = false
        }
    }

    private fun trimSnapshotsToLimit() {
        synchronized(snapshotLock) {
            trimSnapshotsLocked()
            snapshotCount = snapshotsByKey.size
        }
    }

    private fun trimSnapshotsLocked() {
        while (snapshotsByKey.size > maxSnapshots) {
            val eldest = snapshotsByKey.keys.firstOrNull() ?: break
            snapshotsByKey.remove(eldest)
        }
    }

    private fun evictUnreachableSnapshots(keeping: Set<String>) {
        synchronized(snapshotLock) {
            snapshotsByKey.keys.removeIf { it !in keeping }
            snapshotCount = snapshotsByKey.size
        }
    }

    // =========================================================================
    // Internal Navigation State Transitions
    // =========================================================================

    private fun resolveEntryKey(event: FyreNavigationEvent): String {
        if (event.entryKey.isNotEmpty()) return event.entryKey
        val canReuseExisting = when (event.kind) {
            FyreNavigationKind.SAME_DOCUMENT_TRAVERSE, FyreNavigationKind.SAME_DOCUMENT_REPLACE ->
                event.presentationHint != FyrePresentationHint.POP_TO_ROOT
            FyreNavigationKind.COMMITTED ->
                event.presentationHint != FyrePresentationHint.POP_TO_ROOT && event.entryIndex <= currentEntryIndex
            FyreNavigationKind.SAME_DOCUMENT_PUSH -> false
        }
        if (canReuseExisting) {
            existingEntryID(event.entryIndex)?.let { return it }
        }
        val seq = syntheticKeyCounter.incrementAndGet()
        return "fyre-entry-${event.entryIndex}-$seq"
    }

    private fun existingEntryID(index: Int): String? {
        activeFullScreenCover?.takeIf { it.entryIndex == index }?.let { return it.id }
        activeSheet?.takeIf { it.entryIndex == index }?.let { return it.id }
        path.firstOrNull { it.entryIndex == index }?.let { return it.id }
        rootEntry?.takeIf { it.entryIndex == index }?.let { return it.id }
        return null
    }

    private fun applyCommittedOrPush(entry: StackEntry, allowTraversal: Boolean) {
        when (entry.presentationHint) {
            FyrePresentationHint.REPLACE -> {
                applyReplace(entry)
                return
            }

            FyrePresentationHint.POP_TO_ROOT -> {
                activeFullScreenCover = null
                activeSheet = null
                path = emptyList()
                rootEntry = entry
                return
            }

            FyrePresentationHint.SHEET -> {
                if (rootEntry == null) {
                    rootEntry = entry
                } else {
                    activeFullScreenCover = null
                    activeSheet = entry
                }
                return
            }

            FyrePresentationHint.FULL_SCREEN_COVER -> {
                if (rootEntry == null) {
                    rootEntry = entry
                } else {
                    activeFullScreenCover = entry
                }
                return
            }

            FyrePresentationHint.PUSH -> {
                if (rootEntry == null) {
                    rootEntry = entry
                } else {
                    activeFullScreenCover = null
                    activeSheet = null
                    path = path + entry
                }
                return
            }

            null -> Unit
        }

        if (rootEntry == null) {
            rootEntry = entry
            return
        }

        if (allowTraversal && entry.entryIndex <= currentEntryIndex) {
            applyTraverse(entry)
            return
        }

        // Standard push onto the back-stack path
        activeFullScreenCover = null
        activeSheet = null
        path = path + entry
    }

    private fun applyReplace(entry: StackEntry) {
        when {
            activeFullScreenCover != null -> activeFullScreenCover = entry
            activeSheet != null -> activeSheet = entry
            path.isNotEmpty() -> path = path.dropLast(1) + entry
            else -> rootEntry = entry
        }
    }

    private fun applyTraverse(entry: StackEntry) {
        // Dismiss modals above target index
        activeFullScreenCover?.let { cover ->
            if (cover.entryIndex > entry.entryIndex) {
                activeFullScreenCover = null
            } else if (cover.entryIndex == entry.entryIndex) {
                activeFullScreenCover = entry
                return
            }
        }
        activeSheet?.let { sheet ->
            if (sheet.entryIndex > entry.entryIndex) {
                activeSheet = null
            } else if (sheet.entryIndex == entry.entryIndex) {
                activeSheet = entry
                return
            }
        }

        // Check if traversing back to root
        val root = rootEntry
        if (root != null && entry.entryIndex <= root.entryIndex) {
            path = emptyList()
            rootEntry = entry
            return
        }

        // Truncate path to entries <= target index
        val kept = path.filter { it.entryIndex < entry.entryIndex }
        path = if (entry.entryIndex > (root?.entryIndex ?: -1)) {
            kept + entry
        } else {
            kept
        }
    }

    companion object {
        const val DEFAULT_MAX_SNAPSHOTS: Int = 16
    }
}
