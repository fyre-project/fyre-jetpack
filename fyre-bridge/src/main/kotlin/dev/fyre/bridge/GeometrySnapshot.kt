package dev.fyre.bridge

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** Logical coordinate rectangle (in dp/logical points) reported to the engine layout backchannel. */
data class FyreRect(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
) {
    val isValid: Boolean
        get() = x.isFinite() && y.isFinite() &&
            width.isFinite() && height.isFinite() &&
            width >= 0.0 && height >= 0.0

    fun contains(px: Double, py: Double): Boolean {
        if (!isValid || !px.isFinite() || !py.isFinite()) return false
        val maxX = x + width
        val maxY = y + height
        if (!maxX.isFinite() || !maxY.isFinite()) return false
        return px >= x && px <= maxX && py >= y && py <= maxY
    }
}

/** Measured layout box for a live DOM node. */
data class FyreLayoutBox(
    val nodeID: FyreNodeID,
    val frame: FyreRect,
    val isRendered: Boolean = true,
    val zOrder: Int = 0,
)

/** Live scroll offset and content/viewport size for a scrollable container node. */
data class FyreScrollMetrics(
    val scrollX: Double = 0.0,
    val scrollY: Double = 0.0,
    val contentWidth: Double = 0.0,
    val contentHeight: Double = 0.0,
    val viewportWidth: Double = 0.0,
    val viewportHeight: Double = 0.0,
)

/**
 * Thread-safe layout geometry snapshot backed by the native Zig `crane-mock` geometry engine.
 *
 * Shared between Jetpack Compose (`onGloballyPositioned`) and the engine layout backchannel
 * without hopping onto the main thread. Implements [Closeable] for deterministic teardown and
 * registers a phantom-reference cleaner fallback so native memory is always reclaimed.
 */
class GeometrySnapshot : Closeable {
    private val lifecycleLock = ReentrantReadWriteLock()
    private val handleHolder = AtomicLong(
        NativeCraneMock.nativeGeometryCreate().also { h ->
            check(h != 0L) { "Failed to create native crane-mock GeometrySnapshot" }
        },
    )
    private val cleanable = NativeResourceCleaner.register(this, destroyAction(handleHolder))

    // Lightweight metadata not exposed in the 32-byte native rect query, plus text set before first layout.
    private val zOrders = ConcurrentHashMap<FyreNodeID, Int>()
    private val pendingRenderedTexts = ConcurrentHashMap<FyreNodeID, String>()

    val trackedNodeCount: Int
        get() = lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) 0 else NativeCraneMock.nativeGeometryTrackedCount(h).toInt()
        }

    fun updateLayoutBox(
        nodeID: FyreNodeID,
        frame: FyreRect,
        isRendered: Boolean = true,
        zOrder: Int = 0,
    ) {
        if (!frame.x.isFinite() || !frame.y.isFinite() || !frame.width.isFinite() || !frame.height.isFinite()) {
            return
        }
        val clampedW = maxOf(0.0, frame.width)
        val clampedH = maxOf(0.0, frame.height)
        lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) return
            val existingText = pendingRenderedTexts.remove(nodeID)
                ?: NativeCraneMock.nativeGeometryGetRenderedText(h, nodeID)
            zOrders[nodeID] = zOrder
            NativeCraneMock.nativeGeometryUpdateNode(
                handle = h,
                nodeId = nodeID,
                x = frame.x,
                y = frame.y,
                width = clampedW,
                height = clampedH,
                isRendered = isRendered,
                zOrder = zOrder.toLong(),
                hasScroll = false,
                offsetX = 0.0,
                offsetY = 0.0,
                contentWidth = 0.0,
                contentHeight = 0.0,
                viewportWidth = 0.0,
                viewportHeight = 0.0,
                renderedText = existingText,
            )
        }
    }

    fun layoutBox(nodeID: FyreNodeID): FyreLayoutBox? = lifecycleLock.read {
        val h = handleHolder.get()
        if (h == 0L) return null
        val bytes = NativeCraneMock.nativeGeometryGetLayoutBox(h, nodeID) ?: return null
        if (bytes.size < 32) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rect = FyreRect(
            x = bb.double,
            y = bb.double,
            width = bb.double,
            height = bb.double,
        )
        val rendered = NativeCraneMock.nativeGeometryIsRendered(h, nodeID)
        FyreLayoutBox(
            nodeID = nodeID,
            frame = rect,
            isRendered = rendered,
            zOrder = zOrders[nodeID] ?: 0,
        )
    }

    fun allLayoutBoxes(): Map<FyreNodeID, FyreLayoutBox> {
        val out = HashMap<FyreNodeID, FyreLayoutBox>()
        for (nodeID in zOrders.keys) {
            layoutBox(nodeID)?.let { out[nodeID] = it }
        }
        return out
    }

    fun updateScrollMetrics(nodeID: FyreNodeID, metrics: FyreScrollMetrics) {
        if (!metrics.scrollX.isFinite() || !metrics.scrollY.isFinite() ||
            !metrics.contentWidth.isFinite() || !metrics.contentHeight.isFinite() ||
            !metrics.viewportWidth.isFinite() || !metrics.viewportHeight.isFinite()
        ) {
            return
        }
        lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) return
            NativeCraneMock.nativeGeometryUpdateScroll(
                handle = h,
                nodeId = nodeID,
                offsetX = maxOf(0.0, metrics.scrollX),
                offsetY = maxOf(0.0, metrics.scrollY),
                contentWidth = maxOf(0.0, metrics.contentWidth),
                contentHeight = maxOf(0.0, metrics.contentHeight),
                viewportWidth = maxOf(0.0, metrics.viewportWidth),
                viewportHeight = maxOf(0.0, metrics.viewportHeight),
            )
        }
    }

    fun scrollMetrics(nodeID: FyreNodeID): FyreScrollMetrics? = lifecycleLock.read {
        val h = handleHolder.get()
        if (h == 0L) return null
        val bytes = NativeCraneMock.nativeGeometryGetScroll(h, nodeID) ?: return null
        if (bytes.size < 48) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        FyreScrollMetrics(
            scrollX = bb.double,
            scrollY = bb.double,
            contentWidth = bb.double,
            contentHeight = bb.double,
            viewportWidth = bb.double,
            viewportHeight = bb.double,
        )
    }

    fun updateRenderedText(nodeID: FyreNodeID, text: String?) {
        lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) return
            val existingRectBytes = NativeCraneMock.nativeGeometryGetLayoutBox(h, nodeID)
            if (existingRectBytes != null && existingRectBytes.size >= 32) {
                pendingRenderedTexts.remove(nodeID)
                val bb = ByteBuffer.wrap(existingRectBytes).order(ByteOrder.LITTLE_ENDIAN)
                val x = bb.double
                val y = bb.double
                val width = bb.double
                val height = bb.double
                val rendered = NativeCraneMock.nativeGeometryIsRendered(h, nodeID)
                val z = (zOrders[nodeID] ?: 0).toLong()
                NativeCraneMock.nativeGeometryUpdateNode(
                    handle = h,
                    nodeId = nodeID,
                    x = x,
                    y = y,
                    width = width,
                    height = height,
                    isRendered = rendered,
                    zOrder = z,
                    hasScroll = false,
                    offsetX = 0.0,
                    offsetY = 0.0,
                    contentWidth = 0.0,
                    contentHeight = 0.0,
                    viewportWidth = 0.0,
                    viewportHeight = 0.0,
                    renderedText = text,
                )
            } else if (text == null) {
                pendingRenderedTexts.remove(nodeID)
            } else {
                pendingRenderedTexts[nodeID] = text
            }
        }
    }

    fun renderedText(nodeID: FyreNodeID): String? = lifecycleLock.read {
        val h = handleHolder.get()
        if (h == 0L) return null
        NativeCraneMock.nativeGeometryGetRenderedText(h, nodeID) ?: pendingRenderedTexts[nodeID]
    }

    fun updateViewport(metrics: FyreViewportMetrics) {
        if (!metrics.width.isFinite() || !metrics.height.isFinite() || !metrics.scale.isFinite()) return
        val sanitizedWidth = maxOf(0.0, metrics.width)
        val sanitizedHeight = maxOf(0.0, metrics.height)
        val sanitizedScale = if (metrics.scale > 0.0) metrics.scale else 1.0
        val sanitizedHz = if (metrics.refreshRateHz.isFinite() && metrics.refreshRateHz > 0.0) {
            metrics.refreshRateHz
        } else {
            60.0
        }
        lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) return
            NativeCraneMock.nativeGeometryUpdateViewport(
                h,
                sanitizedWidth,
                sanitizedHeight,
                sanitizedScale,
                sanitizedHz,
            )
        }
    }

    fun viewport(): FyreViewportMetrics = lifecycleLock.read {
        val h = handleHolder.get()
        if (h == 0L) return FyreViewportMetrics(0.0, 0.0, 1.0, 60.0)
        val bytes = NativeCraneMock.nativeGeometryGetViewport(h)
            ?: return FyreViewportMetrics(0.0, 0.0, 1.0, 60.0)
        if (bytes.size < 32) return FyreViewportMetrics(0.0, 0.0, 1.0, 60.0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val w = bb.double
        val hgt = bb.double
        val scale = bb.double
        val hz = bb.double.let { if (it.isFinite() && it > 0.0) it else 60.0 }
        FyreViewportMetrics(
            width = w,
            height = hgt,
            scale = scale,
            refreshRateHz = hz,
        )
    }

    fun removeNode(nodeID: FyreNodeID) {
        lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) return
            zOrders.remove(nodeID)
            pendingRenderedTexts.remove(nodeID)
            NativeCraneMock.nativeGeometryRemoveNode(h, nodeID)
        }
    }

    fun removeNodes(nodeIDs: Collection<FyreNodeID>) {
        if (nodeIDs.isEmpty()) return
        lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) return
            for (id in nodeIDs) {
                zOrders.remove(id)
                pendingRenderedTexts.remove(id)
                NativeCraneMock.nativeGeometryRemoveNode(h, id)
            }
        }
    }

    fun reset() {
        lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) return
            zOrders.clear()
            pendingRenderedTexts.clear()
            NativeCraneMock.nativeGeometryReset(h)
        }
    }

    /** Returns the highest-zOrder rendered node whose layout box contains ([x], [y]). */
    fun hitTest(x: Double, y: Double): FyreNodeID? {
        if (!x.isFinite() || !y.isFinite()) return null
        return lifecycleLock.read {
            val h = handleHolder.get()
            if (h == 0L) return null
            val hit = NativeCraneMock.nativeGeometryHitTest(h, x, y)
            if (hit == 0L) null else hit
        }
    }

    override fun close() {
        lifecycleLock.write {
            zOrders.clear()
            pendingRenderedTexts.clear()
            cleanable.clean()
        }
    }

    companion object {
        private fun destroyAction(holder: AtomicLong): () -> Unit = {
            val h = holder.getAndSet(0L)
            if (h != 0L) {
                NativeCraneMock.nativeGeometryDestroy(h)
            }
        }
    }
}
