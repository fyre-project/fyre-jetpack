package dev.fyre.showcase.fixtures

/**
 * View Style Sheets (VSS 1.0 Core) fixtures for `/vss`, combining a framework-agnostic
 * `text/vss` design-token stylesheet (`/styles/tokens.vss`), a Jetpack Compose dialect
 * `text/jetpack+vss` stylesheet (`/styles/jetpack.vss`), and an inline `<style>` block.
 */
object VSSFixtures {
    const val TOKENS_STYLESHEET_PATH: String = "/styles/tokens.vss"
    const val JETPACK_STYLESHEET_PATH: String = "/styles/jetpack.vss"

    /**
     * Framework-agnostic design tokens (`Content-Type: text/vss`) identical in architecture
     * to `liveview-client-swiftui`'s `/styles/tokens.vss`, adapted per color scheme and
     * Android device family via CSS Media Queries Level 4/5.
     */
    val tokensStylesheet: String = """
        @font-face {
            font-family: "VSSEditorial";
            src: url("https://fonts.fyre.local/editorial.ttf") format("truetype");
            font-weight: 400;
            font-style: normal;
            font-display: swap;
        }

        @layer tokens {
            :root {
                --brand-primary: #4f46e5;
                --brand-accent: #6366f1;
                --surface-card: #ffffff;
                --surface-subtle: #f1f5f9;
                --text-muted: #64748b;
                --card-pad: 16;
                --card-radius: 16;
                --heading-size: 22;
            }

            @media (prefers-color-scheme: dark) {
                :root {
                    --brand-primary: #818cf8;
                    --brand-accent: #a5b4fc;
                    --surface-card: #1e293b;
                    --surface-subtle: #0f172a;
                    --text-muted: #94a3b8;
                }
            }

            @media (target: wear-os) {
                :root {
                    --card-pad: 10;
                    --card-radius: 14;
                    --heading-size: 17;
                }
            }

            @media (target: android-tv) {
                :root {
                    --card-pad: 28;
                    --card-radius: 24;
                    --heading-size: 30;
                }
            }
        }
    """.trimIndent()

    /**
     * Jetpack Compose dialect VSS 1.0 stylesheet (`Content-Type: text/jetpack+vss`) exercising
     * `@import`, `@layer`, CSS Nesting (`&`), `var()`, `attr()`, `@supports (element(ElevatedCard))`,
     * `@supports (shadow())`, `reset;`, and multi-class cascade composition.
     */
    val jetpackStylesheet: String = """
        @import url("/styles/tokens.vss") layer(tokens);
        @layer tokens, base, components, utilities;

        @layer base {
            .vss-card {
                fillMaxWidth();
                background(var(--surface-card), RoundedCornerShape(var(--card-radius)));
                border(1.dp, #e2e8f0, RoundedCornerShape(var(--card-radius)));
                padding(var(--card-pad));
            }

            .vss-pill {
                fontSize(11.sp);
                fontWeight(FontWeight.SemiBold);
                color(var(--brand-primary));
                background(var(--brand-primary).copy(alpha = 0.14f), CircleShape);
                padding(horizontal = 10.dp, vertical = 4.dp);
            }

            Text.vss-heading {
                fontSize(var(--heading-size));
                fontWeight(FontWeight.Bold);
                fontFamily("VSSEditorial");
                color(var(--brand-primary));
            }

            Text.vss-caption {
                fontSize(13.sp);
                color(var(--text-muted));
            }

            Button.vss-btn-prominent {
                containerColor(var(--brand-primary));
                contentColor(Color.White);
            }
        }

        @layer components {
            .vss-card {
                &[data-pad] {
                    reset;
                    fillMaxWidth();
                    background(var(--surface-card), RoundedCornerShape(attr(data-radius type(<number>), 16)));
                    border(1.dp, #cbd5e1, RoundedCornerShape(attr(data-radius type(<number>), 16)));
                    padding(attr(data-pad type(<number>), 16));
                }

                &.compact {
                    --card-pad: 8;
                    --card-radius: 10;
                    reset;
                    fillMaxWidth();
                    background(var(--surface-card), RoundedCornerShape(var(--card-radius)));
                    border(1.dp, #cbd5e1, RoundedCornerShape(var(--card-radius)));
                    padding(var(--card-pad));
                }

                &.highlighted {
                    reset;
                    fillMaxWidth();
                    shadow(elevation = 6.dp, shape = RoundedCornerShape(attr(data-radius type(<number>), 16)));
                    background(var(--surface-card), RoundedCornerShape(attr(data-radius type(<number>), 16)));
                    border(2.dp, var(--brand-primary), RoundedCornerShape(attr(data-radius type(<number>), 16)));
                    padding(attr(data-pad type(<number>), 16));
                }

                &.compact.highlighted {
                    reset;
                    fillMaxWidth();
                    shadow(elevation = 6.dp, shape = RoundedCornerShape(var(--card-radius)));
                    background(var(--surface-card), RoundedCornerShape(var(--card-radius)));
                    border(2.dp, var(--brand-primary), RoundedCornerShape(var(--card-radius)));
                    padding(var(--card-pad));
                }

                &.ocean {
                    --brand-primary: #0ea5e9;
                    --brand-accent: #38bdf8;
                }

                &.emerald {
                    --brand-primary: #10b981;
                    --brand-accent: #34d399;
                }

                &.amber {
                    --brand-primary: #f59e0b;
                    --brand-accent: #fbbf24;
                }

                & .vss-subpanel {
                    fillMaxWidth();
                    background(var(--surface-subtle), RoundedCornerShape(12.dp));
                    padding(12.dp);
                }
            }

            .vss-padded {
                fillMaxWidth();
                background(var(--brand-primary).copy(alpha = 0.10f), RoundedCornerShape(10.dp));
                padding(10.dp);
            }

            .vss-emph {
                fontWeight(FontWeight.Bold);
                fontStyle(FontStyle.Italic);
                color(var(--brand-primary));
            }

            @supports (element(ElevatedCard)) and (shadow()) {
                .vss-progressive-card {
                    fillMaxWidth();
                    shadow(elevation = 4.dp, shape = RoundedCornerShape(var(--card-radius)));
                    background(var(--surface-card), RoundedCornerShape(var(--card-radius)));
                    padding(var(--card-pad));
                }
            }

            @supports not (shadow()) {
                .vss-progressive-card {
                    fillMaxWidth();
                    border(1.dp, var(--brand-primary), RoundedCornerShape(var(--card-radius)));
                    background(var(--surface-card), RoundedCornerShape(var(--card-radius)));
                    padding(var(--card-pad));
                }
            }
        }

        @layer utilities {
            .vss-unstyled {
                reset;
                padding(10.dp);
            }
        }
    """.trimIndent()

    /** Interactive `/vss` VML document linked to `/styles/jetpack.vss` + inline `<style>`. */
    val vssStylesheetsVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>View Style Sheets (VSS)</title>
                <link rel="stylesheet" type="text/jetpack+vss" href="/styles/jetpack.vss" />
                <style type="text/jetpack+vss"><![CDATA[
                    .vss-inline-badge {
                        fontSize(11.sp);
                        fontWeight(FontWeight.Bold);
                        color(Color.White);
                        background(var(--brand-primary), CircleShape);
                        padding(horizontal = 10.dp, vertical = 4.dp);
                    }
                ]]></style>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Icon name="Brush" tint="#4f46e5" contentDescription="VSS" />
                            <Text textStyle="headlineSmall" fontWeight="Bold" style="weight(1f)">View Style Sheets (VSS)</Text>
                            <Text class="vss-pill">VSS 1.0 Core</Text>
                        </Row>
                        <Text class="vss-caption">External /styles/jetpack.vss + @import /styles/tokens.vss + inline &lt;style&gt; compiled by LocalVSSEngine with incremental interned commits.</Text>
                    </Column>

                    <Column id="vss-live-card" class="vss-card" data-pad="16" data-radius="16" spacing="12.dp">
                        <Row spacing="8.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Text id="vss-live-heading" class="vss-heading" style="weight(1f)">Editorial Card Surface</Text>
                            <Text id="vss-inline-badge" class="vss-inline-badge">Inline &lt;style&gt;</Text>
                        </Row>

                        <Text id="vss-merged-demo" class="vss-padded vss-emph">Multi-rule cascade: .vss-padded background + .vss-emph bold &amp; italic</Text>

                        <HorizontalDivider />

                        <Column spacing="8.dp" class="vss-subpanel">
                            <Text id="vss-live-status" class="vss-caption">classes: vss-card · theme: default (#4f46e5) · data-pad: 16 · compact: off · highlight: off · reset: off</Text>
                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <Text class="vss-pill">@import</Text>
                                <Text class="vss-pill">@layer</Text>
                                <Text class="vss-pill">var()</Text>
                                <Text class="vss-pill">attr()</Text>
                                <Text class="vss-pill">&amp; nesting</Text>
                                <Text class="vss-pill">reset;</Text>
                            </FlowRow>
                        </Column>
                    </Column>

                    <Column spacing="12.dp" class="vss-card">
                        <Row spacing="8.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Icon name="Tune" tint="#4f46e5" contentDescription="Controls" />
                            <Text textStyle="titleMedium" fontWeight="SemiBold" style="weight(1f)">Live Cascade &amp; Token Controls</Text>
                            <Text class="vss-pill">Zero Reload</Text>
                        </Row>
                        <Text class="vss-caption">Mutate classes, inherited --brand-primary tokens, and data-pad attributes via atomic emitOps diffs.</Text>

                        <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                            <FilledTonalButton id="vss-toggle-compact">
                                <Text id="vss-toggle-compact-label">Compact: Off</Text>
                            </FilledTonalButton>
                            <FilledTonalButton id="vss-toggle-highlight">
                                <Text id="vss-toggle-highlight-label">Highlight: Off</Text>
                            </FilledTonalButton>
                            <OutlinedButton id="vss-toggle-reset">
                                <Text id="vss-toggle-reset-label">Reset: Off</Text>
                            </OutlinedButton>
                        </FlowRow>

                        <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                            <Button id="vss-cycle-theme" class="vss-btn-prominent">
                                <Text id="vss-cycle-theme-label">Theme: Default</Text>
                            </Button>
                            <OutlinedButton id="vss-cycle-pad">
                                <Text id="vss-cycle-pad-label">data-pad: 16</Text>
                            </OutlinedButton>
                        </FlowRow>
                    </Column>

                    <Column id="vss-progressive-card" spacing="8.dp" class="vss-progressive-card">
                        <Row spacing="8.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Icon name="AutoAwesome" tint="#4f46e5" contentDescription="Progressive" />
                            <Text textStyle="titleMedium" fontWeight="SemiBold" style="weight(1f)">@supports &amp; @media</Text>
                            <Text class="vss-pill">Progressive</Text>
                        </Row>
                        <Text class="vss-caption">Probes @supports (element(ElevatedCard)) and (shadow()) directly against FyreElementRegistry capabilities, while /styles/tokens.vss adapts tokens for dark mode, Wear OS, and Android TV.</Text>
                    </Column>

                    <Column spacing="10.dp" class="vss-card">
                        <Text textStyle="labelLarge" color="#64748b">ACTIVE CASCADE LAYERS</Text>
                        <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Text class="vss-pill">1. tokens</Text>
                            <Text textStyle="bodySmall" fontWeight="SemiBold" style="weight(1f)">/styles/tokens.vss (text/vss)</Text>
                            <Text class="vss-caption">@font-face + @media</Text>
                        </Row>
                        <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Text class="vss-pill">2. base</Text>
                            <Text textStyle="bodySmall" fontWeight="SemiBold" style="weight(1f)">.vss-card, .vss-pill, Text.vss-heading</Text>
                            <Text class="vss-caption">Shared primitives</Text>
                        </Row>
                        <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Text class="vss-pill">3. components</Text>
                            <Text textStyle="bodySmall" fontWeight="SemiBold" style="weight(1f)">&amp; nesting, attr(), @supports</Text>
                            <Text class="vss-caption">State &amp; theme variants</Text>
                        </Row>
                        <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Text class="vss-pill">4. utilities</Text>
                            <Text textStyle="bodySmall" fontWeight="SemiBold" style="weight(1f)">.vss-unstyled { reset; padding(10.dp); }</Text>
                            <Text class="vss-caption">Layer override</Text>
                        </Row>
                    </Column>
                </Column>
            </body>
        </vml>
    """.trimIndent()
}
