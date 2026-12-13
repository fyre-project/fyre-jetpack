package dev.fyre.showcase.fixtures

/**
 * Screen 13: Navigation, Sheets & Dialogs (`/navigation`, `/navigation/detail/1`,
 * `/navigation/detail/2`) demonstrating session history push/back/popToRoot, declarative
 * `<ModalBottomSheet>`, `<FullScreenDialog>`, and native Material 3 Alert/Confirm/Prompt dialogs.
 */
object NavigationFixtures {
    const val DETAIL_1_PATH: String = "/navigation/detail/1"
    const val DETAIL_2_PATH: String = "/navigation/detail/2"

    fun navigationRootVML(historyDepth: Int = 0): String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Navigation, Sheets &amp; Dialogs</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                            <Icon name="Layers" tint="#0d9488" contentDescription="Navigation" />
                            <Text textStyle="headlineSmall" fontWeight="Bold" style="weight(1f)">Navigation, Sheets &amp; Dialogs</Text>
                            <Surface color="#ccfbf1" shape="CircleShape">
                                <Text id="nav-stack-badge" fontFamily="Monospace" textStyle="labelSmall" fontWeight="Bold" color="#0f766e" style="padding(horizontal = 10.dp, vertical = 4.dp)">depth $historyDepth · root</Text>
                            </Surface>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Multi-screen session history traversal (navigate, goBack, popToRoot), declarative ModalBottomSheet &amp; FullScreenDialog overlays, and native Alert / Confirm / Prompt bridges.</Text>
                    </Column>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="titleMedium" fontWeight="Bold">Push Navigation Stack</Text>
                                <Text id="nav-history-indicator" fontFamily="Monospace" textStyle="labelSmall" color="#0d9488">/navigation</Text>
                            </Row>
                            <Text textStyle="bodySmall" color="#64748b">Push nested routes onto FyreTabSession history, then step back with goBack() or unwind straight to root with popToRoot().</Text>
                            <Button id="btn-nav-detail-1" containerColor="#0d9488" contentColor="#ffffff" style="fillMaxWidth()">
                                <Row spacing="8.dp" verticalAlignment="CenterVertically">
                                    <Icon name="ArrowForward" tint="#ffffff" contentDescription="Push Detail 1" />
                                    <Text color="#ffffff">Open Detail Screen #1 (/navigation/detail/1)</Text>
                                </Row>
                            </Button>
                            <FilledTonalButton id="btn-nav-detail-2" style="fillMaxWidth()">
                                <Row spacing="8.dp" verticalAlignment="CenterVertically">
                                    <Icon name="ArrowForward" contentDescription="Push Detail 2" />
                                    <Text>Open Detail Screen #2 (/navigation/detail/2)</Text>
                                </Row>
                            </FilledTonalButton>
                        </Column>
                    </ElevatedCard>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="titleMedium" fontWeight="Bold">Modal Presentations</Text>
                                <Text id="nav-modal-status" fontFamily="Monospace" textStyle="labelSmall" color="#64748b">closed</Text>
                            </Row>
                            <Text textStyle="bodySmall" color="#64748b">Declarative ModalBottomSheet and FullScreenDialog sync dismissal back via CustomEvent("dismiss").</Text>
                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <Button id="btn-nav-open-sheet">Open ModalBottomSheet</Button>
                                <FilledTonalButton id="btn-nav-open-cover">Open Full-Screen Cover</FilledTonalButton>
                            </FlowRow>
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Dialogs (Alert, Confirm, Prompt)</Text>
                            <Text textStyle="bodySmall" color="#64748b">Dispatches FyreDialogRequest over the host bridge and echoes your choice back into VML.</Text>
                            <FlowRow spacing="8.dp" verticalSpacing="8.dp">
                                <FilledTonalButton id="btn-nav-dialog-alert">Alert</FilledTonalButton>
                                <FilledTonalButton id="btn-nav-dialog-confirm">Confirm</FilledTonalButton>
                                <Button id="btn-nav-dialog-prompt">Prompt</Button>
                            </FlowRow>
                            <Surface color="#f1f5f9" shape="RoundedCornerShape(10.dp)" style="fillMaxWidth()">
                                <Text id="nav-dialog-result" fontFamily="Monospace" textStyle="bodySmall" color="#334155" style="padding(12.dp)">No dialog response yet.</Text>
                            </Surface>
                        </Column>
                    </OutlinedCard>

                    <ModalBottomSheet id="nav-sheet" open="false">
                        <Column spacing="14.dp" style="fillMaxWidth().padding(20.dp)">
                            <Row spacing="10.dp" verticalAlignment="CenterVertically">
                                <Icon name="Layers" tint="#0d9488" contentDescription="Sheet" />
                                <Text textStyle="titleLarge" fontWeight="Bold">Material 3 Bottom Sheet</Text>
                            </Row>
                            <Text textStyle="bodyMedium" color="#475569">Rendered declaratively via &lt;ModalBottomSheet id="nav-sheet" open="true"&gt;. Swipe down, tap the scrim, or tap Close below to sync open="false".</Text>
                            <Surface color="#f0fdfa" shape="RoundedCornerShape(12.dp)" style="fillMaxWidth()">
                                <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth().padding(12.dp)">
                                    <Text id="nav-sheet-echo" textStyle="bodyMedium" fontWeight="Medium" color="#115e59">Interactive sheet pings: 0</Text>
                                    <FilledTonalButton id="btn-nav-sheet-ping">+1 Ping</FilledTonalButton>
                                </Row>
                            </Surface>
                            <Button id="btn-nav-close-sheet" style="fillMaxWidth()">Close Bottom Sheet</Button>
                        </Column>
                    </ModalBottomSheet>

                    <FullScreenDialog id="nav-cover" open="false">
                        <Column spacing="16.dp" style="fillMaxSize().padding(24.dp)">
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Row spacing="10.dp" verticalAlignment="CenterVertically">
                                    <Icon name="AutoAwesome" tint="#4f46e5" contentDescription="Full-screen cover" />
                                    <Text textStyle="titleLarge" fontWeight="Bold">Full-Screen Cover</Text>
                                </Row>
                                <IconButton id="btn-nav-close-cover-icon" icon="Close" contentDescription="Close cover" />
                            </Row>
                            <HorizontalDivider />
                            <ElevatedCard style="fillMaxWidth()">
                                <Column spacing="12.dp" style="fillMaxWidth().padding(20.dp)">
                                    <Text textStyle="headlineSmall" fontWeight="Bold">Edge-to-Edge FullScreenDialog</Text>
                                    <Text textStyle="bodyMedium" color="#475569">Presented natively inside &lt;FullScreenDialog id="nav-cover" open="true"&gt;. System Back or Close dispatches CustomEvent("dismiss") cleanly.</Text>
                                    <Surface color="#eef2ff" shape="RoundedCornerShape(12.dp)" style="fillMaxWidth()">
                                        <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth().padding(12.dp)">
                                            <Text id="nav-cover-echo" textStyle="bodyMedium" fontWeight="Medium" color="#312e81">Cover interactions: 0</Text>
                                            <FilledTonalButton id="btn-nav-cover-ping">+1 Action</FilledTonalButton>
                                        </Row>
                                    </Surface>
                                </Column>
                            </ElevatedCard>
                            <Spacer style="weight(1f)" />
                            <Button id="btn-nav-close-cover" containerColor="#4f46e5" contentColor="#ffffff" style="fillMaxWidth()">Close Full-Screen Cover</Button>
                        </Column>
                    </FullScreenDialog>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    fun detail1VML(historyDepth: Int = 1): String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Detail Screen #1</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="14.dp" horizontalAlignment="CenterHorizontally" style="fillMaxWidth().padding(24.dp)">
                            <Surface color="#dbeafe" shape="CircleShape">
                                <Text id="nav-detail1-badge" fontFamily="Monospace" textStyle="labelMedium" fontWeight="Bold" color="#1d4ed8" style="padding(horizontal = 12.dp, vertical = 4.dp)">depth $historyDepth · /navigation/detail/1</Text>
                            </Surface>
                            <Icon name="Layers" tint="#2563eb" contentDescription="Detail 1" style="size(44.dp)" />
                            <Text textStyle="headlineSmall" fontWeight="Bold" textAlign="Center">Detail Screen #1</Text>
                            <Text textStyle="bodyMedium" color="#475569" textAlign="Center">Pushed onto the live FyreTabSession history stack. Push Detail Screen #2 to test multi-level unwinding, or go back directly.</Text>
                            <Button id="btn-nav-detail-2" containerColor="#2563eb" contentColor="#ffffff" style="fillMaxWidth()">Push Detail Screen #2</Button>
                            <Row spacing="10.dp" style="fillMaxWidth()">
                                <OutlinedButton id="btn-nav-back" style="weight(1f)">Go Back</OutlinedButton>
                                <FilledTonalButton id="btn-nav-pop-root" style="weight(1f)">Pop to Root</FilledTonalButton>
                            </Row>
                        </Column>
                    </ElevatedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    fun detail2VML(historyDepth: Int = 2): String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Detail Screen #2</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="14.dp" horizontalAlignment="CenterHorizontally" style="fillMaxWidth().padding(24.dp)">
                            <Surface color="#e0e7ff" shape="CircleShape">
                                <Text id="nav-detail2-badge" fontFamily="Monospace" textStyle="labelMedium" fontWeight="Bold" color="#4338ca" style="padding(horizontal = 12.dp, vertical = 4.dp)">depth $historyDepth · /navigation/detail/2</Text>
                            </Surface>
                            <Icon name="AutoAwesome" tint="#4f46e5" contentDescription="Detail 2" style="size(44.dp)" />
                            <Text textStyle="headlineSmall" fontWeight="Bold" textAlign="Center">Detail Screen #2</Text>
                            <Text textStyle="bodyMedium" color="#475569" textAlign="Center">Nested detail route at stack depth $historyDepth. Use Go Back to step one level up or Pop to Root to invoke session.popToRoot().</Text>
                            <Row spacing="10.dp" style="fillMaxWidth()">
                                <OutlinedButton id="btn-nav-back" style="weight(1f)">Go Back</OutlinedButton>
                                <Button id="btn-nav-pop-root" containerColor="#4f46e5" contentColor="#ffffff" style="weight(1f)">Pop to Root</Button>
                            </Row>
                        </Column>
                    </ElevatedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()
}
