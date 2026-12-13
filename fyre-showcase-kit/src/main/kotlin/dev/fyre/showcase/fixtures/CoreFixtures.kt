package dev.fyre.showcase.fixtures

import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreTargetPlatform

/**
 * Getting Started & Controls fixtures (`Counter`, `Device Native`, `Typography`, `Buttons & Chips`,
 * `Forms`, and `Indicators`) using canonical Material 3 Jetpack Compose VML (`<!doctype jetpack+vml>`).
 */
object CoreFixtures {

    // MARK: - 1. Counter & Live Diffs (/counter)

    val counterVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Counter &amp; Live Diffs</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="Bolt" tint="#2563eb" contentDescription="Counter" />
                            <Text textStyle="headlineSmall" fontWeight="Bold">Counter &amp; Live Diffs</Text>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Each tap dispatches a trusted activate event to LocalVMLMockHost and applies atomic RenderOp.SetText diffs without re-parsing the tree.</Text>
                    </Column>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="18.dp" horizontalAlignment="CenterHorizontally" style="fillMaxWidth().padding(24.dp)">
                            <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                <Text id="counter-value" fontSize="64.sp" fontWeight="Bold" color="#2563eb">0</Text>
                                <Text id="counter-status" textStyle="bodyMedium" color="#64748b">Ready · 0 interactions</Text>
                            </Column>

                            <Row spacing="12.dp" horizontalArrangement="Center">
                                <FilledTonalButton id="btn-counter-decrement">
                                    <Row spacing="6.dp" verticalAlignment="CenterVertically">
                                        <Icon name="Remove" contentDescription="Decrement" />
                                        <Text>-1</Text>
                                    </Row>
                                </FilledTonalButton>
                                <Button id="btn-counter-increment">
                                    <Row spacing="6.dp" verticalAlignment="CenterVertically">
                                        <Icon name="Add" contentDescription="Increment" />
                                        <Text>+1</Text>
                                    </Row>
                                </Button>
                            </Row>

                            <HorizontalDivider />

                            <Row spacing="8.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <OutlinedButton id="btn-counter-sub-ten">-10</OutlinedButton>
                                <OutlinedButton id="btn-counter-add-ten">+10</OutlinedButton>
                                <Spacer style="weight(1f)" />
                                <TextButton id="btn-counter-reset">Reset</TextButton>
                            </Row>
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="10.dp" style="fillMaxWidth().padding(16.dp)">
                            <Row spacing="8.dp" verticalAlignment="CenterVertically">
                                <Icon name="Code" tint="#2563eb" contentDescription="Diffs" />
                                <Text textStyle="titleMedium" fontWeight="SemiBold">Recent Atomic Diffs</Text>
                            </Row>
                            <Surface color="#f1f5f9" shape="RoundedCornerShape(12.dp)" style="fillMaxWidth()">
                                <Text id="counter-history" fontFamily="Monospace" textStyle="bodySmall" color="#334155" style="padding(12.dp)">No diffs applied yet — tap any button above.</Text>
                            </Surface>
                        </Column>
                    </OutlinedCard>

                    <Surface color="#eff6ff" shape="RoundedCornerShape(14.dp)" style="fillMaxWidth()">
                        <Row spacing="12.dp" verticalAlignment="CenterVertically" style="padding(14.dp)">
                            <Icon name="AutoAwesome" tint="#2563eb" contentDescription="Fast diffs" />
                            <Column spacing="2.dp" style="weight(1f)">
                                <Text textStyle="titleSmall" fontWeight="SemiBold">Single-node diffing</Text>
                                <Text textStyle="bodySmall" color="#475569">Only the changed Text nodes recompose per tap; surrounding Material 3 cards remain untouched.</Text>
                            </Column>
                        </Row>
                    </Surface>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    // MARK: - 2. Device Native (/device-native)

    fun deviceNativeVML(
        profile: FyreClientProfile,
        acceptHeader: String,
        actionCount: Int = 0,
    ): String {
        val escapedAccept = ShowcaseFixtures.xmlEscape(acceptHeader)
        val targetLabel = when (profile.target) {
            FyreTargetPlatform.ANDROID -> "Android Phone"
            FyreTargetPlatform.TABLET -> "Android Tablet"
            FyreTargetPlatform.FOLDABLE -> "Android Foldable"
            FyreTargetPlatform.WEAR_OS -> "Wear OS"
            FyreTargetPlatform.ANDROID_TV -> "Android TV"
            FyreTargetPlatform.ANDROID_XR -> "Android XR"
        }
        val targetIcon = when (profile.target) {
            FyreTargetPlatform.ANDROID -> "PhoneAndroid"
            FyreTargetPlatform.TABLET, FyreTargetPlatform.FOLDABLE -> "Tablet"
            FyreTargetPlatform.WEAR_OS -> "Watch"
            FyreTargetPlatform.ANDROID_TV -> "Tv"
            FyreTargetPlatform.ANDROID_XR -> "AutoAwesome"
        }
        val accentHex = when (profile.target) {
            FyreTargetPlatform.ANDROID -> "#0d9488"
            FyreTargetPlatform.TABLET -> "#2563eb"
            FyreTargetPlatform.FOLDABLE -> "#7c3aed"
            FyreTargetPlatform.WEAR_OS -> "#ea580c"
            FyreTargetPlatform.ANDROID_TV -> "#4f46e5"
            FyreTargetPlatform.ANDROID_XR -> "#db2777"
        }
        val layoutHighlight = when (profile.target) {
            FyreTargetPlatform.ANDROID ->
                "Single-column thumb-ergonomic Material 3 layout with touch primary input and compact horizontal size class."
            FyreTargetPlatform.TABLET ->
                "Two-column regular-width Material 3 workspace tailored for landscape tablets and stylus/pointer interaction."
            FyreTargetPlatform.FOLDABLE ->
                "Hinge-aware dual-pane foldable layout adapting smoothly between cover and unfolded canvases."
            FyreTargetPlatform.WEAR_OS ->
                "Compact circular-safe OLED wrist layout with rotary crown input, high-contrast pills, and glanceable metrics."
            FyreTargetPlatform.ANDROID_TV ->
                "10-foot living-room D-pad focusable layout with generous typography and horizontal card shelves."
            FyreTargetPlatform.ANDROID_XR ->
                "Spatial Android XR window surface negotiated with spatial=${profile.spatial.wireValue} and gaze input."
        }

        val targetSpecificSection = when (profile.target) {
            FyreTargetPlatform.TABLET, FyreTargetPlatform.FOLDABLE -> """
                <Row spacing="12.dp" style="fillMaxWidth()">
                    <ElevatedCard style="weight(1f)">
                        <Column spacing="6.dp" style="padding(16.dp)">
                            <Text textStyle="labelMedium" color="$accentHex">PRIMARY PANE</Text>
                            <Text textStyle="titleMedium" fontWeight="Bold">Adaptive Split Canvas</Text>
                            <Text textStyle="bodySmall" color="#64748b">Served because Accept negotiated target=${profile.target.wireValue} and h-size=${profile.horizontalSizeClass.wireValue}.</Text>
                        </Column>
                    </ElevatedCard>
                    <OutlinedCard style="weight(1f)">
                        <Column spacing="6.dp" style="padding(16.dp)">
                            <Text textStyle="labelMedium" color="$accentHex">DETAIL PANE</Text>
                            <Text textStyle="titleMedium" fontWeight="Bold">Synchronized Inspector</Text>
                            <Text textStyle="bodySmall" color="#64748b">Orientation: ${profile.orientation.wireValue} · Input: ${profile.input.wireValue}.</Text>
                        </Column>
                    </OutlinedCard>
                </Row>
            """.trimIndent()

            FyreTargetPlatform.WEAR_OS -> """
                <Surface color="#111827" shape="RoundedCornerShape(28.dp)" style="fillMaxWidth()">
                    <Column spacing="10.dp" horizontalAlignment="CenterHorizontally" style="fillMaxWidth().padding(20.dp)">
                        <Icon name="Watch" tint="#fb923c" contentDescription="Wear OS" />
                        <Text textStyle="titleMedium" fontWeight="Bold" color="#ffffff">Glanceable Wrist Card</Text>
                        <Text textStyle="bodySmall" color="#cbd5e1" textAlign="Center">Optimized for rotary crown scrolling and OLED contrast.</Text>
                        <Button id="btn-dn-ping" containerColor="#ea580c" contentColor="#ffffff">Crown Action ($actionCount)</Button>
                    </Column>
                </Surface>
            """.trimIndent()

            FyreTargetPlatform.ANDROID_TV -> """
                <Surface color="#1e1b4b" shape="RoundedCornerShape(20.dp)" style="fillMaxWidth()">
                    <Column spacing="12.dp" style="fillMaxWidth().padding(20.dp)">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="Tv" tint="#a5b4fc" contentDescription="Android TV" />
                            <Text textStyle="titleLarge" fontWeight="Bold" color="#ffffff">10-Foot Focusable Shelf</Text>
                        </Row>
                        <Row spacing="12.dp" style="fillMaxWidth()">
                            <Surface color="#312e81" shape="RoundedCornerShape(14.dp)" style="weight(1f).focusable(true).padding(16.dp)">
                                <Text color="#e0e7ff" fontWeight="SemiBold">Featured Live</Text>
                            </Surface>
                            <Surface color="#312e81" shape="RoundedCornerShape(14.dp)" style="weight(1f).focusable(true).padding(16.dp)">
                                <Text color="#e0e7ff" fontWeight="SemiBold">Spatial Audio</Text>
                            </Surface>
                        </Row>
                        <Button id="btn-dn-ping" containerColor="#6366f1" contentColor="#ffffff">D-Pad Select ($actionCount)</Button>
                    </Column>
                </Surface>
            """.trimIndent()

            FyreTargetPlatform.ANDROID_XR -> """
                <Surface color="#fdf2f8" borderWidth="1.dp" borderColor="#f9a8d4" shape="RoundedCornerShape(22.dp)" style="fillMaxWidth()">
                    <Column spacing="10.dp" style="fillMaxWidth().padding(18.dp)">
                        <Row spacing="8.dp" verticalAlignment="CenterVertically">
                            <Icon name="AutoAwesome" tint="#db2777" contentDescription="Android XR" />
                            <Text textStyle="titleMedium" fontWeight="Bold" color="#9d174d">Spatial XR Window Ornament</Text>
                        </Row>
                        <Text textStyle="bodySmall" color="#831843">Negotiated spatial=${profile.spatial.wireValue}, input=${profile.input.wireValue}, gamut=${profile.gamut.wireValue}.</Text>
                        <Button id="btn-dn-ping" containerColor="#db2777" contentColor="#ffffff">Gaze Pinch ($actionCount)</Button>
                    </Column>
                </Surface>
            """.trimIndent()

            FyreTargetPlatform.ANDROID -> """
                <ElevatedCard style="fillMaxWidth()">
                    <Column spacing="10.dp" style="fillMaxWidth().padding(16.dp)">
                        <Row spacing="8.dp" verticalAlignment="CenterVertically">
                            <Icon name="PhoneAndroid" tint="$accentHex" contentDescription="Android" />
                            <Text textStyle="titleMedium" fontWeight="Bold">Handheld Material 3 Card</Text>
                        </Row>
                        <Text textStyle="bodySmall" color="#475569">Touch-first card layout with compact width and full edge-to-edge scrolling.</Text>
                        <Button id="btn-dn-ping" containerColor="$accentHex" contentColor="#ffffff">Touch Action ($actionCount)</Button>
                    </Column>
                </ElevatedCard>
            """.trimIndent()
        }

        val tabletActionButton = if (profile.target == FyreTargetPlatform.TABLET || profile.target == FyreTargetPlatform.FOLDABLE) {
            """<Button id="btn-dn-ping" containerColor="$accentHex" contentColor="#ffffff">Workspace Action ($actionCount)</Button>"""
        } else {
            ""
        }

        return """
            <!doctype jetpack+vml>
            <vml>
                <head>
                    <title>Device Native · $targetLabel</title>
                </head>
                <body>
                    <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                        <Column spacing="6.dp" style="fillMaxWidth()">
                            <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Icon name="$targetIcon" tint="$accentHex" contentDescription="$targetLabel" />
                                <Text textStyle="headlineSmall" fontWeight="Bold" style="weight(1f)">$targetLabel</Text>
                                <Surface color="#f1f5f9" shape="CircleShape">
                                    <Text textStyle="labelSmall" fontWeight="Bold" color="$accentHex" style="padding(horizontal = 10.dp, vertical = 4.dp)">target=${profile.target.wireValue}</Text>
                                </Surface>
                            </Row>
                            <Text textStyle="bodyMedium" color="#64748b">$layoutHighlight</Text>
                        </Column>

                        $targetSpecificSection
                        $tabletActionButton

                        <OutlinedCard style="fillMaxWidth()">
                            <Column spacing="10.dp" style="fillMaxWidth().padding(16.dp)">
                                <Text textStyle="titleSmall" fontWeight="Bold">Negotiated Environment Parameters</Text>
                                <Row style="fillMaxWidth()" horizontalArrangement="SpaceBetween">
                                    <Text textStyle="bodySmall" color="#64748b">Target / OS</Text>
                                    <Text textStyle="bodySmall" fontFamily="Monospace" fontWeight="SemiBold">${profile.target.wireValue} · Android ${ShowcaseFixtures.xmlEscape(profile.osVersion)}</Text>
                                </Row>
                                <HorizontalDivider />
                                <Row style="fillMaxWidth()" horizontalArrangement="SpaceBetween">
                                    <Text textStyle="bodySmall" color="#64748b">Input / Spatial</Text>
                                    <Text textStyle="bodySmall" fontFamily="Monospace" fontWeight="SemiBold">${profile.input.wireValue} / ${profile.spatial.wireValue}</Text>
                                </Row>
                                <HorizontalDivider />
                                <Row style="fillMaxWidth()" horizontalArrangement="SpaceBetween">
                                    <Text textStyle="bodySmall" color="#64748b">Size Class / Orientation</Text>
                                    <Text textStyle="bodySmall" fontFamily="Monospace" fontWeight="SemiBold">${profile.horizontalSizeClass.wireValue} · ${profile.orientation.wireValue}</Text>
                                </Row>
                                <HorizontalDivider />
                                <Row style="fillMaxWidth()" horizontalArrangement="SpaceBetween">
                                    <Text textStyle="bodySmall" color="#64748b">Appearance / Dynamic Type</Text>
                                    <Text textStyle="bodySmall" fontFamily="Monospace" fontWeight="SemiBold">${profile.colorScheme.wireValue} · ${ShowcaseFixtures.xmlEscape(profile.dynamicType)}</Text>
                                </Row>
                                <HorizontalDivider />
                                <Row style="fillMaxWidth()" horizontalArrangement="SpaceBetween">
                                    <Text textStyle="bodySmall" color="#64748b">Locale / Direction</Text>
                                    <Text textStyle="bodySmall" fontFamily="Monospace" fontWeight="SemiBold">${ShowcaseFixtures.xmlEscape(profile.locale)} (${profile.layoutDirection.wireValue})</Text>
                                </Row>
                            </Column>
                        </OutlinedCard>

                        <OutlinedCard style="fillMaxWidth()">
                            <Column spacing="8.dp" style="fillMaxWidth().padding(16.dp)">
                                <Text textStyle="labelLarge" color="#64748b">RFC 9110 ACCEPT HEADER</Text>
                                <Surface color="#f1f5f9" shape="RoundedCornerShape(10.dp)" style="fillMaxWidth()">
                                    <Text id="dn-accept-header" fontFamily="Monospace" fontSize="11.sp" color="#334155" style="padding(12.dp)">Accept: $escapedAccept</Text>
                                </Surface>
                            </Column>
                        </OutlinedCard>
                    </Column>
                </body>
            </vml>
        """.trimIndent()
    }

    // MARK: - 3. Typography, Web Fonts & Formatters (/typography)

    val typographyVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Typography, Web Fonts &amp; Formatters</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="Edit" tint="#7c3aed" contentDescription="Typography" />
                            <Text textStyle="headlineSmall" fontWeight="Bold">Typography, Web Fonts &amp; Formatters</Text>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Remote @font-face &amp; live HTTPS Google Fonts (.ttf), nested inline Text + Icon spans, AnnotatedString Markdown, number/currency/date formatters, tabular figures, and Material 3 type scale.</Text>
                    </Column>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Row spacing="8.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="titleMedium" fontWeight="Bold" style="weight(1f)">Remote Web Fonts (@font-face)</Text>
                                <Surface color="#ede9fe" shape="CircleShape">
                                    <Text id="font-remote-badge" fontFamily="Monospace" textStyle="labelSmall" fontWeight="Bold" color="#7c3aed" style="padding(horizontal = 10.dp, vertical = 4.dp)">fallback</Text>
                                </Surface>
                            </Row>

                            <Text textStyle="bodySmall" color="#64748b">Loads raw .ttf/.otf binaries via FyreFontResourceFetcher into FyreFontRegistry, caches to disk, and swaps live Compose Text with zero reload.</Text>

                            <Surface color="#f5f3ff" shape="RoundedCornerShape(12.dp)" style="fillMaxWidth()">
                                <Column spacing="8.dp" style="padding(14.dp)">
                                    <Text id="font-editorial-sample" fontFamily="FyreEditorial" fontSize="24.sp" color="#1e1b4b">The quick brown fox jumps over the lazy dog.</Text>
                                    <Text id="font-editorial-italic-sample" fontFamily="FyreEditorial" fontStyle="Italic" fontSize="16.sp" color="#475569">Italic alias resolved smoothly via CSS Fonts Level 4 matching.</Text>
                                    <Text id="font-typewriter-sample" fontFamily="FyreTypewriter" fontSize="15.sp" color="#4f46e5">val swap = FyreFontRegistry.resolve("FyreTypewriter")</Text>
                                    <Text textStyle="bodyMedium" color="#475569">Inline spans swap live: <Text fontFamily="FyreEditorial" fontSize="17.sp" color="#1e1b4b">FyreEditorial</Text> + <Text fontFamily="FyreTypewriter" fontSize="15.sp" color="#4f46e5">FyreTypewriter</Text>.</Text>
                                </Column>
                            </Surface>

                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <Button id="btn-font-load-editorial">Fetch Editorial</Button>
                                <FilledTonalButton id="btn-font-load-typewriter">Fetch Typewriter</FilledTonalButton>
                                <OutlinedButton id="btn-font-reset">Reset Fonts</OutlinedButton>
                            </FlowRow>

                            <HorizontalDivider />

                            <Column spacing="10.dp" style="fillMaxWidth()">
                                <Text textStyle="labelLarge" fontWeight="SemiBold" color="#4f46e5">Live HTTPS Web Fonts (Google Fonts .ttf -&gt; FyreRemoteCustom)</Text>
                                <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                    <FilledTonalButton id="btn-font-load-playfair">Playfair Display</FilledTonalButton>
                                    <FilledTonalButton id="btn-font-load-jetbrains">JetBrains Mono</FilledTonalButton>
                                    <FilledTonalButton id="btn-font-load-pacifico">Pacifico</FilledTonalButton>
                                </FlowRow>
                                <Row spacing="8.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                    <OutlinedTextField id="font-custom-url" label="Custom .ttf / .otf URL" placeholder="https://.../Font-Regular.ttf" value="" singleLine="true" style="weight(1f)" />
                                    <Button id="btn-font-load-url">Fetch URL</Button>
                                </Row>
                                <Surface color="#eef2ff" shape="RoundedCornerShape(12.dp)" style="fillMaxWidth()">
                                    <Text id="font-custom-url-sample" fontFamily="FyreRemoteCustom" fontSize="24.sp" color="#1e1b4b" style="padding(14.dp)">Custom remote font preview — 0123456789</Text>
                                </Surface>
                            </Column>

                            <Text id="font-remote-status" fontFamily="Monospace" textStyle="bodySmall" color="#64748b">Ready — tap Fetch Editorial, a Google Font preset, or any HTTPS .ttf/.otf URL to swap live.</Text>
                        </Column>
                    </ElevatedCard>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Inline Composition &amp; Markdown</Text>
                            <Text textStyle="labelMedium" color="#64748b">NESTED TEXT SPANS &amp; BASELINE ICONS</Text>
                            <Text id="typo-inline-sample" textStyle="bodyLarge">Build native interfaces with <Text fontWeight="Bold" color="#2563eb">Fyre</Text> <Icon name="Bolt" tint="#ea580c" contentDescription="Fast" /> using <Text fontStyle="Italic" color="#7c3aed">nested Text spans</Text>, <Text style="textDecoration(Underline)" color="#0d9488">underlines</Text>, <Text style="textDecoration(LineThrough)" color="#64748b">revisions</Text>, and <Text fontFamily="Monospace" color="#db2777">inline code</Text>.</Text>
                            <Text textStyle="bodyMedium" color="#475569">Direct inline <Icon name="AutoAwesome" tint="#7c3aed" contentDescription="Sparkles" /> Material Icons align cleanly on the <Text fontWeight="SemiBold" color="#0f172a">text baseline</Text>.</Text>
                            <HorizontalDivider />
                            <Text textStyle="labelMedium" color="#64748b">MARKDOWN ATTRIBUTE</Text>
                            <Text id="typo-markdown-sample" textStyle="bodyLarge" markdown="Native **AnnotatedString** Markdown renders *italics*, **bold**, ~~strikethrough~~, `inline code`, and [Compose Docs](https://developer.android.com/compose)." />
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="10.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Formatters &amp; Live Dates</Text>
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="bodyMedium" color="#64748b">Currency (USD)</Text>
                                <Text id="typo-fmt-currency" format="currency" currencyCode="USD" value="1249.95" textStyle="bodyMedium" fontWeight="Bold" tabularFigures="true" />
                            </Row>
                            <HorizontalDivider />
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="bodyMedium" color="#64748b">Percent</Text>
                                <Text id="typo-fmt-percent" format="percent" value="0.875" textStyle="bodyMedium" fontWeight="Bold" tabularFigures="true" />
                            </Row>
                            <HorizontalDivider />
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="bodyMedium" color="#64748b">Number</Text>
                                <Text id="typo-fmt-number" format="number" value="1234567.89" textStyle="bodyMedium" fontWeight="Bold" tabularFigures="true" />
                            </Row>
                            <HorizontalDivider />
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="bodyMedium" color="#64748b">Relative Date</Text>
                                <Text id="typo-date-relative" date="2026-12-12T20:00:00Z" dateStyle="relative" textStyle="bodyMedium" color="#2563eb" tabularFigures="true" />
                            </Row>
                            <HorizontalDivider />
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="bodyMedium" color="#64748b">Date Style</Text>
                                <Text id="typo-date-full" date="2026-12-12T20:00:00Z" dateStyle="date" textStyle="bodyMedium" />
                            </Row>
                            <HorizontalDivider />
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="bodyMedium" color="#64748b">Time Style</Text>
                                <Text id="typo-date-time" date="2026-12-12T20:00:00Z" dateStyle="time" textStyle="bodyMedium" tabularFigures="true" />
                            </Row>
                            <HorizontalDivider />
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="bodySmall" color="#64748b">Tabular Figures (tnum)</Text>
                                <Column horizontalAlignment="End">
                                    <Text id="typo-tabular-row-1" textStyle="bodyMedium" fontWeight="Bold" tabularFigures="true">01:23:45.678</Text>
                                    <Text id="typo-tabular-row-2" textStyle="bodyMedium" fontWeight="Bold" tabularFigures="true">98:76:54.321</Text>
                                </Column>
                            </Row>
                        </Column>
                    </OutlinedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="10.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Material 3 Type Scale</Text>
                            <Text textStyle="displaySmall">Display Small</Text>
                            <HorizontalDivider />
                            <Text textStyle="headlineMedium">Headline Medium</Text>
                            <HorizontalDivider />
                            <Text textStyle="headlineSmall">Headline Small</Text>
                            <HorizontalDivider />
                            <Text textStyle="titleLarge">Title Large</Text>
                            <HorizontalDivider />
                            <Text textStyle="titleMedium">Title Medium</Text>
                            <HorizontalDivider />
                            <Text textStyle="titleSmall">Title Small</Text>
                            <HorizontalDivider />
                            <Text textStyle="bodyLarge">Body Large — clear readable copy for native Android screens.</Text>
                            <HorizontalDivider />
                            <Text textStyle="bodyMedium">Body Medium — secondary paragraphs and card content.</Text>
                            <HorizontalDivider />
                            <Text textStyle="bodySmall" color="#64748b">Body Small — captions, timestamps, and metadata.</Text>
                            <HorizontalDivider />
                            <Row spacing="12.dp" verticalAlignment="CenterVertically">
                                <Text textStyle="labelLarge" color="#7c3aed">Label Large</Text>
                                <Text textStyle="labelMedium" color="#64748b">Label Medium</Text>
                                <Text textStyle="labelSmall" color="#64748b">Label Small</Text>
                            </Row>
                        </Column>
                    </OutlinedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="10.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Weights, Decorations &amp; Overflow</Text>
                            <FlowRow spacing="12.dp" verticalSpacing="6.dp">
                                <Text fontWeight="Light">Light</Text>
                                <Text fontWeight="Normal">Normal</Text>
                                <Text fontWeight="Medium">Medium</Text>
                                <Text fontWeight="SemiBold">SemiBold</Text>
                                <Text fontWeight="Bold">Bold</Text>
                                <Text fontWeight="Black">Black</Text>
                            </FlowRow>
                            <HorizontalDivider />
                            <FlowRow spacing="14.dp" verticalSpacing="6.dp">
                                <Text fontStyle="Italic" color="#7c3aed">Italic emphasis</Text>
                                <Text style="textDecoration(Underline)">Underlined link</Text>
                                <Text style="textDecoration(LineThrough)" color="#64748b">Strikethrough</Text>
                            </FlowRow>
                            <HorizontalDivider />
                            <Text textAlign="Start" style="fillMaxWidth()">Start aligned paragraph</Text>
                            <Text textAlign="Center" style="fillMaxWidth()" color="#7c3aed">Center aligned callout</Text>
                            <Text textAlign="End" style="fillMaxWidth()" color="#64748b">End aligned caption</Text>
                            <HorizontalDivider />
                            <Text maxLines="1" overflow="Ellipsis" style="fillMaxWidth()">Single-line ellipsis truncation keeps dense feeds crisp even when server strings are arbitrarily long across narrow mobile screens.</Text>
                        </Column>
                    </OutlinedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    // MARK: - 5. Buttons, Chips & Menus (/buttons)

    val buttonsAndChipsVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Buttons, Chips &amp; Menus</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="AutoAwesome" tint="#0284c7" contentDescription="Buttons" />
                            <Text textStyle="headlineSmall" fontWeight="Bold">Buttons, Chips &amp; Menus</Text>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">All 6 Material 3 button tiers, chips, Floating Action Buttons, DropdownMenu actions, and native Alert/Confirm/Prompt modal dialogs.</Text>
                    </Column>

                    <Surface color="#f0f9ff" shape="RoundedCornerShape(14.dp)" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically" style="padding(14.dp)">
                            <Icon name="Notifications" tint="#0284c7" contentDescription="Action log" />
                            <Text id="buttons-last-action" textStyle="bodyMedium" fontWeight="Medium" color="#0c4a6e" style="weight(1f)">Tap any button, chip, FAB, menu item, or dialog trigger below.</Text>
                        </Row>
                    </Surface>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Material 3 Button Hierarchy</Text>
                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <Button id="btn-demo-filled">Filled Button</Button>
                                <FilledTonalButton id="btn-demo-tonal">Filled Tonal</FilledTonalButton>
                                <OutlinedButton id="btn-demo-outlined">Outlined</OutlinedButton>
                                <ElevatedButton id="btn-demo-elevated">Elevated</ElevatedButton>
                                <TextButton id="btn-demo-text">Text Button</TextButton>
                                <IconButton id="btn-demo-icon" icon="Favorite" contentDescription="Favorite" />
                            </FlowRow>
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Chips, FABs &amp; DropdownMenu</Text>
                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <FilterChip id="chip-filter-compose" selected="true" label="Jetpack Compose">
                                    <Icon template="leadingIcon" name="Check" contentDescription="Selected" />
                                </FilterChip>
                                <FilterChip id="chip-filter-vss" selected="false" label="VSS 1.0">
                                    <Icon template="leadingIcon" name="Brush" contentDescription="VSS" />
                                </FilterChip>
                                <AssistChip id="chip-assist-share" label="Assist Action">
                                    <Icon template="leadingIcon" name="Share" contentDescription="Share" />
                                </AssistChip>
                            </FlowRow>
                            <HorizontalDivider />
                            <Row spacing="14.dp" verticalAlignment="CenterVertically">
                                <FloatingActionButton id="fab-demo-add" icon="Add" contentDescription="Create" />
                                <ExtendedFloatingActionButton id="fab-demo-extended" icon="Send" text="Compose Diff" />
                            </Row>
                            <HorizontalDivider />
                            <Box>
                                <FilledTonalButton id="btn-demo-menu-open">
                                    <Row spacing="6.dp" verticalAlignment="CenterVertically">
                                        <Text>Open Actions Menu</Text>
                                        <Icon name="KeyboardArrowDown" contentDescription="Open menu" />
                                    </Row>
                                </FilledTonalButton>
                                <DropdownMenu id="demo-dropdown-menu" expanded="false">
                                    <DropdownMenuItem id="menu-item-share" text="Share Snapshot">
                                        <Icon template="leadingIcon" name="Share" contentDescription="Share" />
                                    </DropdownMenuItem>
                                    <DropdownMenuItem id="menu-item-duplicate" text="Duplicate Card">
                                        <Icon template="leadingIcon" name="Layers" contentDescription="Duplicate" />
                                    </DropdownMenuItem>
                                    <DropdownMenuItem id="menu-item-archive" text="Archive Item">
                                        <Icon template="leadingIcon" name="Delete" tint="#dc2626" contentDescription="Archive" />
                                    </DropdownMenuItem>
                                </DropdownMenu>
                            </Box>
                        </Column>
                    </OutlinedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Native Material 3 Dialogs</Text>
                            <Text textStyle="bodySmall" color="#64748b">Triggers FyreDialogRequest over the bridge and echoes user input back via emitOps.</Text>
                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <FilledTonalButton id="btn-dialog-alert">Show Alert</FilledTonalButton>
                                <FilledTonalButton id="btn-dialog-confirm">Show Confirm</FilledTonalButton>
                                <Button id="btn-dialog-prompt">Show Prompt</Button>
                            </FlowRow>
                        </Column>
                    </OutlinedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    // MARK: - 6. Form Controls (/forms)

    val formsVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Form Controls</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="Tune" tint="#4338ca" contentDescription="Forms" />
                            <Text textStyle="headlineSmall" fontWeight="Bold">Form Controls</Text>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Bidirectional FyreControlState synchronization across text fields, Switch, Checkbox, RadioButton, and Slider with live server echo.</Text>
                    </Column>

                    <Surface color="#eef2ff" shape="RoundedCornerShape(14.dp)" style="fillMaxWidth()">
                        <Column spacing="4.dp" style="padding(14.dp)">
                            <Text textStyle="labelMedium" fontWeight="Bold" color="#4338ca">LIVE BRIDGE STATE ECHO</Text>
                            <Text id="forms-state-echo" fontFamily="Monospace" textStyle="bodySmall" color="#1e1b4b">name="Ada Lovelace" · note="VML" · liveSync=true · terms=true · plan=Pro · volume=65</Text>
                        </Column>
                    </Surface>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="14.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Text Inputs</Text>
                            <OutlinedTextField id="form-name" label="Display Name" placeholder="Enter your name" value="Ada Lovelace" supportingText="Two-way FyreControlState.Text" style="fillMaxWidth()" />
                            <TextField id="form-note" label="Quick Note" placeholder="Write a status note" value="VML" style="fillMaxWidth()" />
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Toggles, Choices &amp; Slider</Text>

                            <Row verticalAlignment="CenterVertically" horizontalArrangement="SpaceBetween" style="fillMaxWidth()">
                                <Column spacing="2.dp" style="weight(1f)">
                                    <Text textStyle="bodyLarge" fontWeight="Medium">Live Diff Sync</Text>
                                    <Text textStyle="bodySmall" color="#64748b">Stream atomic RenderOp updates</Text>
                                </Column>
                                <Switch id="form-switch-sync" checked="true" />
                            </Row>

                            <HorizontalDivider />

                            <Checkbox id="form-checkbox-terms" checked="true">
                                <Text textStyle="bodyMedium">Enable offline lifecycle template cache</Text>
                            </Checkbox>

                            <HorizontalDivider />

                            <Column spacing="6.dp" style="fillMaxWidth()">
                                <Text textStyle="labelLarge" color="#64748b">Deployment Tier</Text>
                                <Row spacing="16.dp" verticalAlignment="CenterVertically">
                                    <Row spacing="4.dp" verticalAlignment="CenterVertically">
                                        <RadioButton id="form-radio-starter" selected="false" />
                                        <Text textStyle="bodyMedium">Starter</Text>
                                    </Row>
                                    <Row spacing="4.dp" verticalAlignment="CenterVertically">
                                        <RadioButton id="form-radio-pro" selected="true" />
                                        <Text textStyle="bodyMedium">Pro</Text>
                                    </Row>
                                    <Row spacing="4.dp" verticalAlignment="CenterVertically">
                                        <RadioButton id="form-radio-enterprise" selected="false" />
                                        <Text textStyle="bodyMedium">Enterprise</Text>
                                    </Row>
                                </Row>
                            </Column>

                            <HorizontalDivider />

                            <Column spacing="4.dp" style="fillMaxWidth()">
                                <Row horizontalArrangement="SpaceBetween" style="fillMaxWidth()">
                                    <Text textStyle="bodyMedium" fontWeight="Medium">Render Budget</Text>
                                    <Text id="form-slider-label" fontFamily="Monospace" textStyle="labelLarge" color="#4338ca">65%</Text>
                                </Row>
                                <Slider id="form-slider-volume" value="65" min="0" max="100" step="5" style="fillMaxWidth()" />
                            </Column>

                            <Row horizontalArrangement="End" style="fillMaxWidth()">
                                <OutlinedButton id="btn-forms-reset">Reset Form</OutlinedButton>
                            </Row>
                        </Column>
                    </OutlinedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    // MARK: - 7. Indicators & States (/indicators)

    val indicatorsVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Indicators &amp; States</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="Speed" tint="#16a34a" contentDescription="Indicators" />
                            <Text textStyle="headlineSmall" fontWeight="Bold">Indicators &amp; States</Text>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Determinate and indeterminate Material 3 progress indicators paired with live Badge and BadgedBox counters.</Text>
                    </Column>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="16.dp" style="fillMaxWidth().padding(16.dp)">
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="titleMedium" fontWeight="Bold">Determinate Progress</Text>
                                <Text id="ind-progress-label" fontFamily="Monospace" textStyle="titleMedium" fontWeight="Bold" color="#16a34a">65%</Text>
                            </Row>

                            <LinearProgressIndicator id="ind-linear" progress="0.65" color="#16a34a" style="fillMaxWidth().height(8.dp)" />

                            <Row spacing="20.dp" verticalAlignment="CenterVertically">
                                <CircularProgressIndicator id="ind-circular" progress="0.65" color="#16a34a" strokeWidth="5.dp" style="size(56.dp)" />
                                <Column spacing="4.dp" style="weight(1f)">
                                    <Text textStyle="bodyMedium" fontWeight="Medium">Bundle Sync Progress</Text>
                                    <Text textStyle="bodySmall" color="#64748b">Mutated live via RenderOp.SetAttribute("progress", ...).</Text>
                                </Column>
                            </Row>

                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <OutlinedButton id="btn-ind-dec">-10%</OutlinedButton>
                                <Button id="btn-ind-inc">+10%</Button>
                                <FilledTonalButton id="btn-ind-complete">Complete (100%)</FilledTonalButton>
                                <TextButton id="btn-ind-reset">Reset</TextButton>
                            </FlowRow>
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="14.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Indeterminate Activity</Text>
                            <LinearProgressIndicator style="fillMaxWidth()" />
                            <Row spacing="14.dp" verticalAlignment="CenterVertically">
                                <CircularProgressIndicator strokeWidth="3.dp" style="size(28.dp)" />
                                <Text textStyle="bodySmall" color="#64748b">Omit progress/value to render continuous Material 3 indeterminate indicators.</Text>
                            </Row>
                        </Column>
                    </OutlinedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="14.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Badges &amp; BadgedBox</Text>
                            <Row spacing="24.dp" verticalAlignment="CenterVertically">
                                <BadgedBox id="ind-badged-inbox" badge="3">
                                    <Icon name="Notifications" tint="#16a34a" contentDescription="Notifications" style="size(32.dp)" />
                                </BadgedBox>
                                <BadgedBox badge="NEW">
                                    <Icon name="Email" tint="#2563eb" contentDescription="Messages" style="size(32.dp)" />
                                </BadgedBox>
                                <Badge id="ind-standalone-badge" containerColor="#16a34a" contentColor="#ffffff" text="3 unread" />
                            </Row>
                            <Row spacing="8.dp">
                                <FilledTonalButton id="btn-ind-badge-add">+1 Alert</FilledTonalButton>
                                <OutlinedButton id="btn-ind-badge-clear">Clear</OutlinedButton>
                            </Row>
                        </Column>
                    </OutlinedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()
}
