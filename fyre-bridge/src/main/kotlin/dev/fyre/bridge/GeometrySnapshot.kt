package dev.fyre.bridge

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
 * Thread-safe layout geometry snapshot shared between Jetpack Compose (`onGloballyPositioned`)
 * and Crane's layout vtable without hopping onto the main thread.
 */
class GeometrySnapshot {
    private val lock = ReentrantReadWriteLock()
    private val layoutBoxes = HashMap<FyreNodeID, FyreLayoutBox>()
    private val scrollMetrics = HashMap<FyreNodeID, FyreScrollMetrics>()
    private val renderedTexts = HashMap<FyreNodeID, String>()
    private var viewportMetrics: FyreViewportMetrics = FyreViewportMetrics(0.0, 0.0, 1.0)

    fun updateLayoutBox(
        nodeID: FyreNodeID,
        frame: FyreRect,
        isRendered: Boolean = true,
        zOrder: Int = 0,
    ) {
        if (!frame.x.isFinite() || !frame.y.isFinite() || !frame.width.isFinite() || !frame.height.isFinite()) {
            return
        }
        val clamped = FyreRect(
            x = frame.x,
            y = frame.y,
            width = maxOf(0.0, frame.width),
            height = maxOf(0.0, frame.height),
        )
        lock.write {
            layoutBoxes[nodeID] = FyreLayoutBox(
                nodeID = nodeID,
                frame = clamped,
                isRendered = isRendered,
                zOrder = zOrder,
            )
        }
    }

    fun layoutBox(nodeID: FyreNodeID): FyreLayoutBox? = lock.read { layoutBoxes[nodeID] }

    fun allLayoutBoxes(): Map<FyreNodeID, FyreLayoutBox> = lock.read { layoutBoxes.toMap() }

    fun updateScrollMetrics(nodeID: FyreNodeID, metrics: FyreScrollMetrics) {
        if (!metrics.scrollX.isFinite() || !metrics.scrollY.isFinite() ||
            !metrics.contentWidth.isFinite() || !metrics.contentHeight.isFinite() ||
            !metrics.viewportWidth.isFinite() || !metrics.viewportHeight.isFinite()
        ) {
            return
        }
        val sanitized = FyreScrollMetrics(
            scrollX = maxOf(0.0, metrics.scrollX),
            scrollY = maxOf(0.0, metrics.scrollY),
            contentWidth = maxOf(0.0, metrics.contentWidth),
            contentHeight = maxOf(0.0, metrics.contentHeight),
            viewportWidth = maxOf(0.0, metrics.viewportWidth),
            viewportHeight = maxOf(0.0, metrics.viewportHeight),
        )
        lock.write { scrollMetrics[nodeID] = sanitized }
    }

    fun scrollMetrics(nodeID: FyreNodeID): FyreScrollMetrics? = lock.read { scrollMetrics[nodeID] }

    fun updateRenderedText(nodeID: FyreNodeID, text: String?) {
        lock.write {
            if (text == null) renderedTexts.remove(nodeID) else renderedTexts[nodeID] = text
        }
    }

    fun renderedText(nodeID: FyreNodeID): String? = lock.read { renderedTexts[nodeID] }

    fun updateViewport(metrics: FyreViewportMetrics) {
        if (!metrics.width.isFinite() || !metrics.height.isFinite() || !metrics.scale.isFinite()) return
        val sanitized = FyreViewportMetrics(
            width = maxOf(0.0, metrics.width),
            height = maxOf(0.0, metrics.height),
            scale = if (metrics.scale > 0.0) metrics.scale else 1.0,
        )
        lock.write { viewportMetrics = sanitized }
    }

    fun viewport(): FyreViewportMetrics = lock.read { viewportMetrics }

    fun removeNode(nodeID: FyreNodeID) {
        lock.write {
            layoutBoxes.remove(nodeID)
            scrollMetrics.remove(nodeID)
            renderedTexts.remove(nodeID)
        }
    }

    fun removeNodes(nodeIDs: Collection<FyreNodeID>) {
        if (nodeIDs.isEmpty()) return
        lock.write {
            for (id in nodeIDs) {
                layoutBoxes.remove(id)
                scrollMetrics.remove(id)
                renderedTexts.remove(id)
            }
        }
    }

    fun reset() {
        lock.write {
            layoutBoxes.clear()
            scrollMetrics.clear()
            renderedTexts.clear()
        }
    }

    /** Returns the highest-zOrder rendered node whose layout box contains ([x], [y]). */
    fun hitTest(x: Double, y: Double): FyreNodeID? {
        if (!x.isFinite() || !y.isFinite()) return null
        return lock.read {
            var winner: FyreLayoutBox? = null
            for (box in layoutBoxes.values) {
                if (!box.isRendered) continue
                if (!box.frame.contains(x, y)) continue
                val current = winner
                if (current == null ||
                    box.zOrder > current.zOrder ||
                    (box.zOrder == current.zOrder && box.nodeID > current.nodeID)
                ) {
                    winner = box
                }
            }
            winner?.nodeID
        }
    }
}
