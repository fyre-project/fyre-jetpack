package dev.fyre.showcase.fixtures

/**
 * Navigation & Runtime fixtures:
 * - Screen 14: Lifecycle & PWA (`/lifecycle`, `/lifecycle/cached`, `/lifecycle/uncached`, `/lifecycle/503`)
 * - Screen 15: Resiliency & Diagnostics (`/resiliency`)
 * - Screen 16: Live Burst Benchmark (`/benchmark`)
 */
object RuntimeFixtures {
    const val LIFECYCLE_CACHED_PATH: String = "/lifecycle/cached"
    const val LIFECYCLE_UNCACHED_PATH: String = "/lifecycle/uncached"
    const val LIFECYCLE_503_PATH: String = "/lifecycle/503"
    const val BENCHMARK_ROW_COUNT: Int = 20
    const val BENCHMARK_ROUNDS_PER_BURST: Int = 10
    const val BENCHMARK_OPS_PER_BURST: Int = BENCHMARK_ROW_COUNT * BENCHMARK_ROUNDS_PER_BURST

    /**
     * Tier 3 app-bundled VML §5 `<head>` lifecycle templates registered on [dev.fyre.jetpack.core.FyreLifecycleTemplateStore]
     * as an amber fallback before any live remote `<head>` override is fetched.
     */
    val bundledLifecycleVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <Column template="launch" presentation="replace" spacing="12.dp" horizontalAlignment="CenterHorizontally" style="padding(24.dp)">
                    <Surface color="#ffedd5" shape="CircleShape">
                        <Text textStyle="labelSmall" fontWeight="Bold" color="#c2410c" style="padding(horizontal = 12.dp, vertical = 4.dp)">App-Bundled Fallback (Tier 3)</Text>
                    </Surface>
                    <CircularProgressIndicator color="#ea580c" />
                    <Text textStyle="titleMedium" fontWeight="Bold">Starting Fyre Jetpack Showcase</Text>
                </Column>

                <Surface template="connecting" presentation="overlay" color="#fff7ed" borderWidth="1.dp" borderColor="#fdba74" shape="CircleShape">
                    <Row spacing="10.dp" verticalAlignment="CenterVertically" style="padding(horizontal = 16.dp, vertical = 10.dp)">
                        <CircularProgressIndicator color="#ea580c" strokeWidth="2.dp" style="size(18.dp)" />
                        <Text textStyle="labelLarge" color="#9a3412">Connecting (Tier 3 Fallback)…</Text>
                    </Row>
                </Surface>

                <ElevatedCard template="disconnected" presentation="overlay" style="fillMaxWidth()">
                    <Column spacing="10.dp" style="fillMaxWidth().padding(16.dp)">
                        <Row spacing="8.dp" verticalAlignment="CenterVertically">
                            <Icon name="WifiOff" tint="#ea580c" contentDescription="Offline" />
                            <Text textStyle="titleSmall" fontWeight="Bold">Offline (Tier 3 Fallback)</Text>
                        </Row>
                        <Text context="errorMessage" textStyle="bodySmall" color="#64748b">Connection lost. Retry when network returns.</Text>
                        <Row spacing="8.dp">
                            <Button action="retry">Retry</Button>
                            <OutlinedButton action="back">Dismiss</OutlinedButton>
                        </Row>
                    </Column>
                </ElevatedCard>

                <Column template="error" presentation="replace" spacing="12.dp" horizontalAlignment="CenterHorizontally" style="padding(24.dp)">
                    <Icon name="Warning" tint="#ea580c" contentDescription="Error" style="size(40.dp)" />
                    <Text textStyle="titleLarge" fontWeight="Bold">Unable to Load Route</Text>
                    <Text context="errorMessage" textStyle="bodyMedium" color="#64748b" textAlign="Center">An unexpected error prevented this route from loading.</Text>
                    <Row spacing="10.dp">
                        <Button action="retry">Retry</Button>
                        <OutlinedButton action="back">Back</OutlinedButton>
                    </Row>
                </Column>
            </head>
        </vml>
    """.trimIndent()

    // MARK: - 11. Lifecycle & PWA (/lifecycle)

    val lifecycleAndPWAVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Lifecycle &amp; PWA</title>

                <Column template="launch" presentation="replace" spacing="14.dp" horizontalAlignment="CenterHorizontally" style="padding(28.dp)">
                    <Surface color="#f3e8ff" shape="CircleShape">
                        <Text textStyle="labelSmall" fontWeight="Bold" color="#7e22ce" style="padding(horizontal = 12.dp, vertical = 4.dp)">Server &lt;head&gt; Override (Tier 1)</Text>
                    </Surface>
                    <Icon name="Wifi" tint="#9333ea" contentDescription="Launch" style="size(40.dp)" />
                    <Text textStyle="headlineSmall" fontWeight="Bold">Fyre Lifecycle &amp; PWA</Text>
                    <CircularProgressIndicator color="#9333ea" />
                    <Text textStyle="bodyMedium" color="#64748b" textAlign="Center">Branded launch template declared inside &lt;head&gt; and persisted per origin.</Text>
                </Column>

                <Surface template="connecting" presentation="overlay" color="#faf5ff" borderWidth="1.dp" borderColor="#d8b4fe" shape="CircleShape" shadowElevation="4.dp">
                    <Row spacing="10.dp" verticalAlignment="CenterVertically" style="padding(horizontal = 16.dp, vertical = 10.dp)">
                        <CircularProgressIndicator color="#9333ea" strokeWidth="2.dp" style="size(18.dp)" />
                        <Text textStyle="labelLarge" color="#6b21a8">Reconnecting live route…</Text>
                    </Row>
                </Surface>

                <ElevatedCard template="disconnected" presentation="overlay" style="fillMaxWidth()">
                    <Column spacing="10.dp" style="fillMaxWidth().padding(18.dp)">
                        <Row spacing="8.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Icon name="WifiOff" tint="#9333ea" contentDescription="Offline" />
                            <Text textStyle="titleMedium" fontWeight="Bold" style="weight(1f)">Offline Overlay (Tier 1)</Text>
                            <Surface color="#f3e8ff" contentColor="#7e22ce" shape="CircleShape">
                                <Text textStyle="labelSmall" fontWeight="Bold" color="#7e22ce" style="padding(horizontal = 8.dp, vertical = 3.dp)">overlay</Text>
                            </Surface>
                        </Row>
                        <Text context="errorMessage" textStyle="bodySmall" color="#64748b">This route is not in the offline cache. Your live DOM state stays intact underneath.</Text>
                        <Text context="failedURL" fontFamily="Monospace" textStyle="labelSmall" color="#64748b">/lifecycle/uncached</Text>
                        <Row spacing="10.dp" horizontalArrangement="End" style="fillMaxWidth()">
                            <OutlinedButton action="back">Dismiss</OutlinedButton>
                            <Button action="retry" containerColor="#9333ea" contentColor="#ffffff">Retry</Button>
                        </Row>
                    </Column>
                </ElevatedCard>

                <Column template="error" presentation="replace" spacing="14.dp" horizontalAlignment="CenterHorizontally" style="fillMaxWidth().padding(28.dp)">
                    <Surface color="#f3e8ff" contentColor="#7e22ce" shape="CircleShape">
                        <Text textStyle="labelSmall" fontWeight="Bold" color="#7e22ce" style="padding(horizontal = 12.dp, vertical = 4.dp)">Server &lt;head&gt; Override (Tier 1)</Text>
                    </Surface>
                    <Icon name="ErrorOutline" tint="#dc2626" contentDescription="Server Error" style="size(44.dp)" />
                    <Surface color="#fee2e2" contentColor="#b91c1c" shape="CircleShape">
                        <Row spacing="6.dp" style="padding(horizontal = 12.dp, vertical = 4.dp)">
                            <Text textStyle="labelMedium" fontWeight="Bold" color="#b91c1c">HTTP</Text>
                            <Text context="statusCode" textStyle="labelMedium" fontWeight="Bold" fontFamily="Monospace" color="#b91c1c">503</Text>
                        </Row>
                    </Surface>
                    <Text textStyle="headlineSmall" fontWeight="Bold" textAlign="Center">Server Error Takeover</Text>
                    <Text context="errorMessage" textStyle="bodyMedium" color="#64748b" textAlign="Center">Upstream server failed while loading this route.</Text>
                    <Text context="failedURL" fontFamily="Monospace" textStyle="labelSmall" color="#64748b">/lifecycle/503</Text>
                    <FlowRow spacing="10.dp" verticalSpacing="8.dp">
                        <Button action="retry" containerColor="#9333ea" contentColor="#ffffff">Retry</Button>
                        <FilledTonalButton action="reload">Reload</FilledTonalButton>
                        <OutlinedButton action="back">Back to App</OutlinedButton>
                    </FlowRow>
                </Column>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Icon name="Wifi" tint="#9333ea" contentDescription="Lifecycle" />
                            <Text textStyle="headlineSmall" fontWeight="Bold" style="weight(1f)">Lifecycle &amp; PWA</Text>
                            <Surface color="#f3e8ff" shape="CircleShape">
                                <Text textStyle="labelSmall" fontWeight="Bold" color="#7e22ce" style="padding(horizontal = 10.dp, vertical = 4.dp)">VML §5</Text>
                            </Surface>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Live &lt;head&gt; launch, connecting, disconnected, and error templates override Tier 3 bundled fallbacks and cooperate with offline PWA route caching.</Text>
                    </Column>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Live State Preservation Under Overlays</Text>
                            <Text textStyle="bodySmall" color="#64748b">Increment this counter before triggering an offline miss overlay or HTTP 503 error takeover to verify the live DOM tree stays intact underneath.</Text>
                            <Surface tonalElevation="3.dp" shape="RoundedCornerShape(12.dp)" style="fillMaxWidth()">
                                <Row verticalAlignment="CenterVertically" horizontalArrangement="SpaceBetween" style="fillMaxWidth().padding(14.dp)">
                                    <Column spacing="2.dp">
                                        <Text textStyle="labelMedium" color="#64748b">Preserved Counter</Text>
                                        <Text id="lifecycle-counter-value" fontSize="36.sp" fontWeight="Bold" color="#9333ea">0</Text>
                                    </Column>
                                    <Button id="btn-lifecycle-increment" containerColor="#9333ea" contentColor="#ffffff">Increment</Button>
                                </Row>
                            </Surface>
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="10.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Route &amp; Recovery Scenarios</Text>
                            <FilledTonalButton id="btn-lifecycle-go-cached" style="fillMaxWidth()">Open Offline-Cached Route (/lifecycle/cached)</FilledTonalButton>
                            <FilledTonalButton id="btn-lifecycle-go-uncached" style="fillMaxWidth()">Open Network-Only Route (/lifecycle/uncached)</FilledTonalButton>
                            <OutlinedButton id="btn-lifecycle-go-503" style="fillMaxWidth()">Trigger HTTP 503 Error (/lifecycle/503)</OutlinedButton>
                        </Column>
                    </OutlinedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="8.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="labelLarge" color="#64748b">4-TIER TEMPLATE CASCADE</Text>
                            <Text textStyle="bodySmall">1. Live Remote &lt;head&gt; — active server templates (purple)</Text>
                            <Text textStyle="bodySmall">2. Disk Cache — persisted per-origin up to 128 KB</Text>
                            <Text textStyle="bodySmall">3. App-Bundled — embedded VML fallback (amber)</Text>
                            <Text textStyle="bodySmall">4. Built-In — Material 3 client safety net</Text>
                        </Column>
                    </OutlinedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    val lifecycleCachedVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Offline-Cached Route</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" horizontalAlignment="CenterHorizontally" style="fillMaxWidth().padding(24.dp)">
                            <Surface color="#dcfce7" shape="CircleShape">
                                <Text textStyle="labelMedium" fontWeight="Bold" color="#15803d" style="padding(horizontal = 12.dp, vertical = 4.dp)">PWA Offline Cache Hit</Text>
                            </Surface>
                            <Icon name="CheckCircle" tint="#16a34a" contentDescription="Cached" style="size(44.dp)" />
                            <Text textStyle="headlineSmall" fontWeight="Bold" textAlign="Center">Served From Offline Cache</Text>
                            <Text textStyle="bodyMedium" color="#64748b" textAlign="Center">Route /lifecycle/cached succeeded even while offline simulation is enabled, keeping connectionState == Connected.</Text>
                            <Button id="btn-lifecycle-back-home" containerColor="#16a34a" contentColor="#ffffff">Back to Lifecycle Home</Button>
                        </Column>
                    </ElevatedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    val lifecycleUncachedVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Network-Only Route</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" horizontalAlignment="CenterHorizontally" style="fillMaxWidth().padding(24.dp)">
                            <Surface color="#e0e7ff" shape="CircleShape">
                                <Text textStyle="labelMedium" fontWeight="Bold" color="#4338ca" style="padding(horizontal = 12.dp, vertical = 4.dp)">Online Network Response</Text>
                            </Surface>
                            <Icon name="Cloud" tint="#4f46e5" contentDescription="Online" style="size(44.dp)" />
                            <Text textStyle="headlineSmall" fontWeight="Bold" textAlign="Center">Loaded Online Successfully</Text>
                            <Text textStyle="bodyMedium" color="#64748b" textAlign="Center">Route /lifecycle/uncached is network-only. Enable Offline mode and open it again to observe the Tier 1 disconnected overlay.</Text>
                            <Button id="btn-lifecycle-back-home">Back to Lifecycle Home</Button>
                        </Column>
                    </ElevatedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    // MARK: - 15. Resiliency & Diagnostics (/resiliency)

    val resiliencyLabVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Resiliency &amp; Diagnostics</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="Warning" tint="#dc2626" contentDescription="Resiliency" />
                            <Text textStyle="headlineSmall" fontWeight="Bold">Resiliency &amp; Diagnostics</Text>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Browser-grade fault isolation powered by FyreDiagnostics. Inject malformed VML tags, casing typos, bad modifiers, or NaN/inverted sliders safely without crashing Compose.</Text>
                    </Column>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="titleMedium" fontWeight="Bold">Fault Injection Lab</Text>
                                <Surface color="#fee2e2" shape="CircleShape">
                                    <Text id="res-fault-count" fontFamily="Monospace" textStyle="labelSmall" fontWeight="Bold" color="#b91c1c" style="padding(horizontal = 10.dp, vertical = 4.dp)">0 faults injected</Text>
                                </Surface>
                            </Row>
                            <Text textStyle="bodySmall" color="#64748b">Each trigger injects a real adversarial subtree into the sandbox below, emitting structured diagnostics while keeping surrounding controls alive.</Text>
                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <FilledTonalButton id="btn-res-unknown-tag">Unknown Tag</FilledTonalButton>
                                <FilledTonalButton id="btn-res-casing-typo">&lt;column&gt; Typo</FilledTonalButton>
                                <FilledTonalButton id="btn-res-bad-modifier">Bad Modifier</FilledTonalButton>
                                <FilledTonalButton id="btn-res-nan-slider">NaN / Inverted Slider</FilledTonalButton>
                                <OutlinedButton id="btn-res-clear">Clear Sandbox</OutlinedButton>
                            </FlowRow>
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="labelMedium" color="#64748b">Live Diagnostics Counter</Text>
                                <Text id="res-diag-count" fontFamily="Monospace" textStyle="labelMedium" fontWeight="Bold" color="#dc2626">0 diagnostics captured</Text>
                            </Row>
                            <Surface color="#fef2f2" borderWidth="1.dp" borderColor="#fecaca" shape="RoundedCornerShape(12.dp)" style="fillMaxWidth()">
                                <Column id="res-fault-stage" spacing="8.dp" style="fillMaxWidth().padding(12.dp)">
                                    <Text id="res-stage-placeholder" textStyle="bodySmall" color="#991b1b">Sandbox clean — tap any fault injector above.</Text>
                                </Column>
                            </Surface>
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="8.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="labelLarge" color="#64748b">DIAGNOSTIC CODE REFERENCE</Text>
                            <Text fontFamily="Monospace" textStyle="bodySmall">FYRE-TAG-001 · Unknown element degrades to rendering children</Text>
                            <Text fontFamily="Monospace" textStyle="bodySmall">FYRE-TAG-002 · Casing typo (&lt;column&gt;) suggests &lt;Column&gt;</Text>
                            <Text fontFamily="Monospace" textStyle="bodySmall">FYRE-MOD-001 · Unknown modifier skipped safely</Text>
                            <Text fontFamily="Monospace" textStyle="bodySmall">FYRE-MOD-002 · Invalid modifier arguments isolated</Text>
                            <Text fontFamily="Monospace" textStyle="bodySmall">FYRE-ATTR-001 · NaN / inverted Slider range normalized to 0..1</Text>
                        </Column>
                    </OutlinedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    // MARK: - 16. Live Burst Benchmark (/benchmark)

    val benchmarkVML: String = buildString {
        appendLine("<!doctype jetpack+vml>")
        appendLine("<vml>")
        appendLine("    <head>")
        appendLine("        <title>Live Burst Benchmark</title>")
        appendLine("    </head>")
        appendLine("    <body>")
        appendLine("""        <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">""")
        appendLine("""            <Column spacing="6.dp" style="fillMaxWidth()">""")
        appendLine("""                <Row spacing="10.dp" verticalAlignment="CenterVertically">""")
        appendLine("""                    <Icon name="Bolt" tint="#d97706" contentDescription="Benchmark" />""")
        appendLine("""                    <Text textStyle="headlineSmall" fontWeight="Bold">Live Burst Benchmark</Text>""")
        appendLine("""                </Row>""")
        appendLine("""                <Text textStyle="bodyMedium" color="#64748b">Dispatches $BENCHMARK_OPS_PER_BURST atomic RenderOp.SetText mutations per burst across $BENCHMARK_ROW_COUNT live rows with nearest-rank p50, p95, and latest commit latency metrics.</Text>""")
        appendLine("""            </Column>""")
        appendLine()
        appendLine("""            <ElevatedCard style="fillMaxWidth()">""")
        appendLine("""                <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">""")
        appendLine("""                    <FlowRow spacing="8.dp" verticalSpacing="8.dp">""")
        appendLine("""                        <Button id="btn-bench-run" containerColor="#d97706" contentColor="#ffffff">Run 200-Op Burst</Button>""")
        appendLine("""                        <FilledTonalButton id="btn-bench-run-5x">Run 5x (1,000 ops)</FilledTonalButton>""")
        appendLine("""                        <OutlinedButton id="btn-bench-reset">Reset Stats</OutlinedButton>""")
        appendLine("""                    </FlowRow>""")
        appendLine("""                    <Row spacing="8.dp" style="fillMaxWidth()">""")
        appendLine("""                        <Surface tonalElevation="4.dp" shape="RoundedCornerShape(10.dp)" style="weight(1f)">""")
        appendLine("""                            <Column spacing="2.dp" style="padding(10.dp)">""")
        appendLine("""                                <Text textStyle="labelSmall" color="#d97706">Latest</Text>""")
        appendLine("""                                <Text id="bench-latest" fontFamily="Monospace" textStyle="titleSmall" fontWeight="Bold" tabularFigures="true">-- ms</Text>""")
        appendLine("""                            </Column>""")
        appendLine("""                        </Surface>""")
        appendLine("""                        <Surface tonalElevation="3.dp" shape="RoundedCornerShape(10.dp)" style="weight(1f)">""")
        appendLine("""                            <Column spacing="2.dp" style="padding(10.dp)">""")
        appendLine("""                                <Text textStyle="labelSmall" color="#64748b">p50</Text>""")
        appendLine("""                                <Text id="bench-p50" fontFamily="Monospace" textStyle="titleSmall" fontWeight="Bold" tabularFigures="true">-- ms</Text>""")
        appendLine("""                            </Column>""")
        appendLine("""                        </Surface>""")
        appendLine("""                        <Surface tonalElevation="3.dp" shape="RoundedCornerShape(10.dp)" style="weight(1f)">""")
        appendLine("""                            <Column spacing="2.dp" style="padding(10.dp)">""")
        appendLine("""                                <Text textStyle="labelSmall" color="#64748b">p95</Text>""")
        appendLine("""                                <Text id="bench-p95" fontFamily="Monospace" textStyle="titleSmall" fontWeight="Bold" tabularFigures="true">-- ms</Text>""")
        appendLine("""                            </Column>""")
        appendLine("""                        </Surface>""")
        appendLine("""                    </Row>""")
        appendLine("""                    <Row spacing="8.dp" style="fillMaxWidth()">""")
        appendLine("""                        <Surface tonalElevation="3.dp" shape="RoundedCornerShape(10.dp)" style="weight(1f)">""")
        appendLine("""                            <Column spacing="2.dp" style="padding(10.dp)">""")
        appendLine("""                                <Text textStyle="labelSmall" color="#64748b">Bursts Run</Text>""")
        appendLine("""                                <Text id="bench-bursts" fontFamily="Monospace" textStyle="titleSmall" fontWeight="Bold" tabularFigures="true">0</Text>""")
        appendLine("""                            </Column>""")
        appendLine("""                        </Surface>""")
        appendLine("""                        <Surface tonalElevation="3.dp" shape="RoundedCornerShape(10.dp)" style="weight(1f)">""")
        appendLine("""                            <Column spacing="2.dp" style="padding(10.dp)">""")
        appendLine("""                                <Text textStyle="labelSmall" color="#64748b">Total Ops</Text>""")
        appendLine("""                                <Text id="bench-total-ops" fontFamily="Monospace" textStyle="titleSmall" fontWeight="Bold" tabularFigures="true">0 ops</Text>""")
        appendLine("""                            </Column>""")
        appendLine("""                        </Surface>""")
        appendLine("""                    </Row>""")
        appendLine("""                    <Text id="bench-summary" fontFamily="Monospace" textStyle="bodySmall" color="#64748b">Idle — tap Run 200-Op Burst to benchmark $BENCHMARK_OPS_PER_BURST atomic RenderOp mutations.</Text>""")
        appendLine("""                </Column>""")
        appendLine("""            </ElevatedCard>""")
        appendLine()
        appendLine("""            <OutlinedCard style="fillMaxWidth()">""")
        appendLine("""                <Column spacing="6.dp" style="fillMaxWidth().padding(16.dp)">""")
        appendLine("""                    <Text textStyle="titleSmall" fontWeight="Bold">Live Diff Target Slots ($BENCHMARK_ROW_COUNT Rows)</Text>""")
        appendLine("""                    <HorizontalDivider />""")
        for (i in 0 until BENCHMARK_ROW_COUNT) {
            appendLine("""                    <Row horizontalArrangement="SpaceBetween" style="fillMaxWidth()">""")
            appendLine("""                        <Text textStyle="labelMedium" color="#64748b">Slot #${i + 1}</Text>""")
            appendLine("""                        <Text id="bench-row-$i" fontFamily="Monospace" textStyle="labelMedium" tabularFigures="true">idle</Text>""")
            appendLine("""                    </Row>""")
        }
        appendLine("""                </Column>""")
        appendLine("""            </OutlinedCard>""")
        appendLine("""        </Column>""")
        appendLine("    </body>")
        appendLine("</vml>")
    }.trimIndent()
}
