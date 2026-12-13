package dev.fyre.jetpack

import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.GeometrySnapshot
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.bridge.RenderCommit
import dev.fyre.bridge.RenderOp
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreNodeStore
import dev.fyre.jetpack.modifiers.ModifierParser
import dev.fyre.jetpack.registry.FyreElementRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.ceil

/**
 * Deterministic JVM performance budget benchmarks executed by `./scripts/benchmark.sh`.
 */
class FyrePerformanceBenchmarkTests {

    @Test
    fun burst200OpCommitLatencyBudget() = runBlocking {
        val host = LocalVMLMockHost()
        val children = (1..20).joinToString("") { i -> "<Text id=\"item-$i\">Row $i</Text>" }
        host.registerRoute("/bench", "<!doctype jetpack+vml><vml><body><Column>$children</Column></body></vml>")
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab(initialURL = "https://bench.fyre.local/bench")
        val targetNode = session.store.nodeByExplicitID("item-1")!!
        val textTargetId = targetNode.children.firstOrNull()?.id ?: targetNode.id

        // Warm-up
        repeat(10) { i ->
            host.emitOps(session.tabID, listOf(RenderOp.SetText(textTargetId, "Warm $i")))
        }

        val latenciesMs = DoubleArray(200)
        for (i in 0 until 200) {
            val t0 = System.nanoTime()
            host.emitOps(session.tabID, listOf(RenderOp.SetText(textTargetId, "Tick $i")))
            latenciesMs[i] = (System.nanoTime() - t0) / 1_000_000.0
        }
        latenciesMs.sort()
        val p50 = latenciesMs[(ceil(0.50 * latenciesMs.size).toInt() - 1).coerceIn(0, latenciesMs.lastIndex)]
        val p95 = latenciesMs[(ceil(0.95 * latenciesMs.size).toInt() - 1).coerceIn(0, latenciesMs.lastIndex)]
        println(String.format(Locale.US, "BENCHMARK 200-op emitOps burst: p50=%.3fms p95=%.3fms", p50, p95))

        assertTrue("Expected 200-op p50 < 25ms, got ${p50}ms", p50 < 25.0)
        assertTrue("Expected 200-op p95 < 50ms, got ${p95}ms", p95 < 50.0)
        engine.shutdown()
    }

    @Test
    fun thousandNodeTreeApplyAndPaintOrderBudget() {
        val geometry = GeometrySnapshot()
        val store = FyreNodeStore(geometry = geometry)
        val children = (2L..1001L).map { id ->
            FyreSubtreeNode(
                id = id,
                kind = FyreNodeKind.ELEMENT,
                tagName = "Text",
                attributes = mapOf("id" to "n-$id", "text" to "Item $id"),
            )
        }
        val root = FyreSubtreeNode(
            id = 1L,
            kind = FyreNodeKind.ELEMENT,
            tagName = "Column",
            children = children,
        )

        val t0 = System.nanoTime()
        assertTrue(store.apply(RenderCommit(tabID = 1L, sequence = 1L, ops = listOf(RenderOp.ResetDocument(root)))))
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        println(String.format(Locale.US, "BENCHMARK 1001-node ResetDocument + treePaintOrder: %.3fms", elapsedMs))

        assertEquals(1001, store.nodeCount)
        assertEquals(1001, store.treePaintOrder.size)
        assertEquals(1000, store.treePaintOrder[1001L])
        assertTrue("Expected 1001-node tree reset < 250ms, got ${elapsedMs}ms", elapsedMs < 250.0)
        geometry.close()
    }

    @Test
    fun modifierParserLruCacheThroughputAndDialectManifestBudget() = runBlocking {
        val registry = FyreElementRegistry.standard()
        val parser = ModifierParser(registry, maxCacheEntries = 512)
        val node = FyreNode(id = 1L, kind = FyreNodeKind.ELEMENT, tagName = "Text")
        val statements = (1..64).map { i -> "padding(${i}.dp).fontSize(${12 + (i % 10)}.sp)" }

        // Cold pass
        val coldStart = System.nanoTime()
        for (stmt in statements) {
            parser.parse(stmt, node = node)
        }
        val coldMs = (System.nanoTime() - coldStart) / 1_000_000.0

        // Warm LRU cache pass (64 * 20 = 1,280 parses)
        val warmStart = System.nanoTime()
        repeat(20) {
            for (stmt in statements) {
                parser.parse(stmt, node = node)
            }
        }
        val warmMs = (System.nanoTime() - warmStart) / 1_000_000.0
        println(String.format(Locale.US, "BENCHMARK ModifierParser LRU: cold64=%.3fms warm1280=%.3fms", coldMs, warmMs))
        assertEquals(64, parser.cacheSize)
        assertTrue("Expected 1280 cached parses < 250ms, got ${warmMs}ms", warmMs < 250.0)

        // DialectManifest boot-time wire round-trip budget
        val host = LocalVMLMockHost()
        val engine = FyreEngine(host = host, registry = registry, mainDispatcher = Dispatchers.Unconfined)
        val bootStart = System.nanoTime()
        engine.start()
        val manifest = host.queryDialectManifest()
        val bootMs = (System.nanoTime() - bootStart) / 1_000_000.0
        println(String.format(Locale.US, "BENCHMARK Boot DialectManifest (%d elements): %.3fms", manifest?.elements?.size ?: 0, bootMs))
        assertNotNull(manifest)
        assertTrue("Expected boot DialectManifest round-trip < 500ms, got ${bootMs}ms", bootMs < 500.0)
        engine.shutdown()
    }
}
