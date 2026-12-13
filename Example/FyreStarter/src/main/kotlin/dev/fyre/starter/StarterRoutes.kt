package dev.fyre.starter

import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreNodeID
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.bridge.RenderOp
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal self-contained VML (`text/jetpack+vml`) & VSS (`text/jetpack+vss`) routes for
 * FyreStarter demonstrating 4-tier lifecycle templates, offline caching, RFC 9110 `Accept`
 * content negotiation, and atomic `emitOps` counter updates.
 */
object StarterRoutes {
    const val ORIGIN: String = "https://starter.fyre.local"
    const val HOME_URL: String = "$ORIGIN/"
    const val PROFILE_URL: String = "$ORIGIN/profile"
    const val STYLESHEET_PATH: String = "/styles/starter.vss"

    val starterStylesheet: String = """
        @layer base {
            .starter-screen {
                fillMaxSize();
                padding(20.dp);
            }
            .starter-card {
                fillMaxWidth();
                padding(16.dp);
            }
            Text.starter-title {
                fontSize(24.sp);
                fontWeight(FontWeight.Bold);
            }
            Text.starter-counter {
                fontSize(36.sp);
                fontWeight(FontWeight.Bold);
            }
        }
    """.trimIndent()

    fun homeDocument(initialCount: Int = 0): String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Fyre Starter</title>
                <link rel="stylesheet" href="$STYLESHEET_PATH" type="text/jetpack+vss" />
                <Column template="launch" style="fillMaxSize().padding(24.dp)" verticalArrangement="Center" horizontalAlignment="CenterHorizontally">
                    <Text textStyle="headlineSmall">Fyre Starter</Text>
                    <Text textStyle="bodyMedium">Preparing Jetpack Compose runtime...</Text>
                </Column>
                <Column template="connecting" style="fillMaxSize().padding(24.dp)" verticalArrangement="Center" horizontalAlignment="CenterHorizontally" spacing="12.dp">
                    <CircularProgressIndicator />
                    <Text textStyle="bodyMedium">Connecting to Fyre Starter...</Text>
                </Column>
                <Column template="disconnected" style="fillMaxSize().padding(24.dp)" verticalArrangement="Center" horizontalAlignment="CenterHorizontally" spacing="12.dp">
                    <Text textStyle="titleMedium">You are offline</Text>
                    <Text textStyle="bodySmall">Cached screens remain available while disconnected.</Text>
                    <Button action="retry">Retry</Button>
                </Column>
                <Column template="error" style="fillMaxSize().padding(24.dp)" verticalArrangement="Center" horizontalAlignment="CenterHorizontally" spacing="12.dp">
                    <Text textStyle="titleMedium">Unable to load route</Text>
                    <Text context="errorMessage" />
                    <Button action="retry">Try Again</Button>
                </Column>
            </head>
            <body cache="offline">
                <Column class="starter-screen" spacing="16.dp">
                    <Text class="starter-title">Fyre Jetpack Starter</Text>
                    <Card class="starter-card">
                        <Column spacing="12.dp">
                            <Text textStyle="labelLarge">Atomic RenderOp Counter</Text>
                            <Text id="counter-value" class="starter-counter">$initialCount</Text>
                            <Row spacing="12.dp">
                                <OutlinedButton id="btn-dec">-1</OutlinedButton>
                                <Button id="btn-inc">+1</Button>
                            </Row>
                        </Column>
                    </Card>
                    <NavigationLink id="nav-profile" href="$PROFILE_URL" title="Inspect Accept Negotiation (/profile)" />
                </Column>
            </body>
        </vml>
    """.trimIndent()

    fun profileDocument(profile: FyreClientProfile?, acceptHeader: String): String {
        val target = profile?.target ?: FyreTargetPlatform.ANDROID
        val layoutHint = when (target) {
            FyreTargetPlatform.TABLET, FyreTargetPlatform.FOLDABLE -> "Two-pane adaptive surface"
            FyreTargetPlatform.WEAR_OS -> "Compact circular Wear layout"
            FyreTargetPlatform.ANDROID_TV -> "10-foot D-pad focus layout"
            FyreTargetPlatform.ANDROID_XR -> "Spatial floating glass window"
            FyreTargetPlatform.ANDROID -> "Compact mobile layout"
        }
        return """
            <!doctype jetpack+vml>
            <vml>
                <head>
                    <title>Client Profile</title>
                    <link rel="stylesheet" href="$STYLESHEET_PATH" type="text/jetpack+vss" />
                </head>
                <body>
                    <Column class="starter-screen" spacing="12.dp">
                        <Text class="starter-title">Accept Negotiation</Text>
                        <Card class="starter-card">
                            <Column spacing="8.dp">
                                <Text id="profile-target">Target: ${target.wireValue}</Text>
                                <Text id="profile-layout">Layout: $layoutHint</Text>
                                <Text id="profile-accept">Accept: $acceptHeader</Text>
                            </Column>
                        </Card>
                        <OutlinedButton id="btn-home">Back Home</OutlinedButton>
                    </Column>
                </body>
            </vml>
        """.trimIndent()
    }

    /** Creates a wired [LocalVMLMockHost] serving all starter routes & atomic interactivity. */
    fun createConfiguredHost(): LocalVMLMockHost {
        val counter = AtomicInteger(0)
        val host = LocalVMLMockHost()
        host.registerOfflineCachedStylesheet(STYLESHEET_PATH, starterStylesheet)
        host.registerDynamicOfflineCachedRoute("/") { _, _, _ -> homeDocument(counter.get()) }
        host.registerDynamicRoute("/profile") { _, profile, acceptHeader ->
            if (acceptHeader.contains("text/jetpack+vml")) {
                profileDocument(profile, acceptHeader)
            } else {
                homeDocument(counter.get())
            }
        }
        host.onInput { h, tabId, event ->
            if (event is FyreInputEvent.Activate) {
                val root = h.nodeSnapshot(tabId)
                val activated = findByNodeId(root, event.nodeID)
                when (activated?.attributes?.get("id")) {
                    "btn-inc" -> {
                        val next = counter.incrementAndGet()
                        val textNode = findByElementId(root, "counter-value")
                        val textChild = textNode?.children?.firstOrNull()
                        val targetId = textChild?.id ?: textNode?.id
                        if (targetId != null) {
                            h.emitOps(tabId, listOf(RenderOp.SetText(targetId, next.toString())))
                        }
                    }

                    "btn-dec" -> {
                        val next = counter.decrementAndGet()
                        val textNode = findByElementId(root, "counter-value")
                        val textChild = textNode?.children?.firstOrNull()
                        val targetId = textChild?.id ?: textNode?.id
                        if (targetId != null) {
                            h.emitOps(tabId, listOf(RenderOp.SetText(targetId, next.toString())))
                        }
                    }

                    "btn-home" -> {
                        h.loadVML(homeDocument(counter.get()), tabId, HOME_URL)
                    }
                }
            }
        }
        return host
    }

    private fun findByNodeId(node: FyreSubtreeNode?, targetId: FyreNodeID): FyreSubtreeNode? {
        if (node == null) return null
        if (node.id == targetId) return node
        for (child in node.children) {
            findByNodeId(child, targetId)?.let { return it }
        }
        return null
    }

    private fun findByElementId(node: FyreSubtreeNode?, explicitId: String): FyreSubtreeNode? {
        if (node == null) return null
        if (node.attributes["id"] == explicitId) return node
        for (child in node.children) {
            findByElementId(child, explicitId)?.let { return it }
        }
        return null
    }
}
