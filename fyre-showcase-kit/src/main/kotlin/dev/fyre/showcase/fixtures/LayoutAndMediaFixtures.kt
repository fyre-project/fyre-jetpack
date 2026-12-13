package dev.fyre.showcase.fixtures

/**
 * Layout, Collections, and Shapes/Colors/Effects fixtures (`Stacks, Grids & Adaptive`,
 * `Lists, Tabs & Grids`, and `Shapes, Colors & Effects`).
 */
object LayoutAndMediaFixtures {

    // MARK: - 8. Stacks, Grids & Adaptive (/layout)

    val layoutAndGridsVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Stacks, Grids &amp; Adaptive</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="Layers" tint="#059669" contentDescription="Layout" />
                            <Text textStyle="headlineSmall" fontWeight="Bold">Stacks, Grids &amp; Adaptive</Text>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Compose Column, Row, Box overlay alignment, FlowRow wrapping, proportional weight(), Surface, and Material 3 Card tiers.</Text>
                    </Column>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Proportional Row weight()</Text>
                            <Row spacing="8.dp" style="fillMaxWidth()">
                                <Surface color="#059669" contentColor="#ffffff" shape="RoundedCornerShape(10.dp)" style="weight(1f)">
                                    <Text textStyle="labelLarge" textAlign="Center" style="fillMaxWidth().padding(12.dp)">1f</Text>
                                </Surface>
                                <Surface color="#0d9488" contentColor="#ffffff" shape="RoundedCornerShape(10.dp)" style="weight(2f)">
                                    <Text textStyle="labelLarge" textAlign="Center" style="fillMaxWidth().padding(12.dp)">2f</Text>
                                </Surface>
                                <Surface color="#14b8a6" contentColor="#ffffff" shape="RoundedCornerShape(10.dp)" style="weight(1f)">
                                    <Text textStyle="labelLarge" textAlign="Center" style="fillMaxWidth().padding(12.dp)">1f</Text>
                                </Surface>
                            </Row>
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Box Layered Alignment</Text>
                            <Box style="fillMaxWidth().height(120.dp).background(#ecfdf5, RoundedCornerShape(14.dp)).border(1.dp, #a7f3d0, RoundedCornerShape(14.dp)).padding(12.dp)">
                                <Surface color="#059669" contentColor="#ffffff" shape="CircleShape" style="align(TopStart)">
                                    <Text textStyle="labelSmall" style="padding(horizontal = 10.dp, vertical = 4.dp)">TopStart</Text>
                                </Surface>
                                <Surface color="#047857" contentColor="#ffffff" shape="RoundedCornerShape(12.dp)" style="align(Center)">
                                    <Text textStyle="titleSmall" fontWeight="Bold" style="padding(horizontal = 14.dp, vertical = 8.dp)">Centered Box</Text>
                                </Surface>
                                <Surface color="#065f46" contentColor="#ffffff" shape="CircleShape" style="align(BottomEnd)">
                                    <Text textStyle="labelSmall" style="padding(horizontal = 10.dp, vertical = 4.dp)">BottomEnd</Text>
                                </Surface>
                            </Box>
                        </Column>
                    </OutlinedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">FlowRow Adaptive Wrap</Text>
                            <FlowRow spacing="8.dp" verticalSpacing="8.dp" style="fillMaxWidth()">
                                <Surface color="#d1fae5" shape="CircleShape"><Text textStyle="labelMedium" color="#065f46" style="padding(horizontal = 12.dp, vertical = 6.dp)">Column</Text></Surface>
                                <Surface color="#d1fae5" shape="CircleShape"><Text textStyle="labelMedium" color="#065f46" style="padding(horizontal = 12.dp, vertical = 6.dp)">Row</Text></Surface>
                                <Surface color="#d1fae5" shape="CircleShape"><Text textStyle="labelMedium" color="#065f46" style="padding(horizontal = 12.dp, vertical = 6.dp)">Box</Text></Surface>
                                <Surface color="#d1fae5" shape="CircleShape"><Text textStyle="labelMedium" color="#065f46" style="padding(horizontal = 12.dp, vertical = 6.dp)">FlowRow</Text></Surface>
                                <Surface color="#d1fae5" shape="CircleShape"><Text textStyle="labelMedium" color="#065f46" style="padding(horizontal = 12.dp, vertical = 6.dp)">Surface</Text></Surface>
                                <Surface color="#d1fae5" shape="CircleShape"><Text textStyle="labelMedium" color="#065f46" style="padding(horizontal = 12.dp, vertical = 6.dp)">ElevatedCard</Text></Surface>
                                <Surface color="#d1fae5" shape="CircleShape"><Text textStyle="labelMedium" color="#065f46" style="padding(horizontal = 12.dp, vertical = 6.dp)">OutlinedCard</Text></Surface>
                            </FlowRow>
                        </Column>
                    </OutlinedCard>

                    <Column spacing="10.dp" style="fillMaxWidth()">
                        <Text textStyle="titleMedium" fontWeight="Bold">Material 3 Card Surfaces</Text>
                        <Card style="fillMaxWidth()">
                            <Column spacing="4.dp" style="padding(16.dp)">
                                <Text textStyle="titleSmall" fontWeight="Bold">Filled Card</Text>
                                <Text textStyle="bodySmall" color="#475569">Default container tone for grouped content.</Text>
                            </Column>
                        </Card>
                        <ElevatedCard style="fillMaxWidth()">
                            <Column spacing="4.dp" style="padding(16.dp)">
                                <Text textStyle="titleSmall" fontWeight="Bold">ElevatedCard</Text>
                                <Text textStyle="bodySmall" color="#475569">Adds subtle tonal and shadow separation.</Text>
                            </Column>
                        </ElevatedCard>
                        <OutlinedCard style="fillMaxWidth()">
                            <Column spacing="4.dp" style="padding(16.dp)">
                                <Text textStyle="titleSmall" fontWeight="Bold">OutlinedCard</Text>
                                <Text textStyle="bodySmall" color="#475569">Crisp 1dp hairline border with zero shadow weight.</Text>
                            </Column>
                        </OutlinedCard>
                        <HorizontalDivider thickness="1.dp" />
                        <Surface color="#f8fafc" tonalElevation="2.dp" borderWidth="1.dp" borderColor="#e2e8f0" shape="RoundedCornerShape(14.dp)" style="fillMaxWidth()">
                            <Row spacing="12.dp" verticalAlignment="CenterVertically" style="padding(14.dp)">
                                <Icon name="CheckCircle" tint="#059669" contentDescription="Surface" />
                                <Text textStyle="bodySmall" color="#334155">Custom Surface with tonalElevation, borderWidth &amp; RoundedCornerShape.</Text>
                            </Row>
                        </Surface>
                    </Column>
                </Column>
            </body>
        </vml>
    """.trimIndent()

    // MARK: - 9. Lists, Tabs & Grids (/collections)

    private data class CollectionCatalogItem(
        val id: String,
        val headline: String,
        val supporting: String,
        val category: String,
        val icon: String,
        val badge: String,
    )

    private val catalogItems = listOf(
        CollectionCatalogItem("item-col", "Column & Row", "Linear flex stacks with spacedBy & weight()", "layout", "Layers", "Layout"),
        CollectionCatalogItem("item-lazy", "LazyColumn & LazyRow", "Virtualized viewport recycling lists", "layout", "List", "Lazy"),
        CollectionCatalogItem("item-btn", "Material 3 Buttons", "Filled, Tonal, Outlined, Elevated & FAB", "controls", "Bolt", "M3"),
        CollectionCatalogItem("item-form", "Two-Way Form State", "TextField, Switch, Checkbox, Slider", "controls", "Tune", "Live"),
        CollectionCatalogItem("item-vss", "VSS 1.0 Cascade", "@layer, var(), attr(), @media & @supports", "runtime", "Brush", "VSS"),
        CollectionCatalogItem("item-pwa", "Lifecycle & PWA", "4-tier <head> templates & offline cache", "runtime", "Wifi", "PWA"),
    )

    fun collectionsVML(
        selectedTabIndex: Int = 0,
        filterOnlyCore: Boolean = false,
    ): String {
        val visibleItems = when {
            filterOnlyCore -> catalogItems.filter { it.category == "layout" || it.category == "controls" }
            selectedTabIndex == 1 -> catalogItems.filter { it.category == "layout" || it.category == "controls" }
            else -> catalogItems
        }

        val listRowsMarkup = visibleItems.joinToString("\n") { item ->
            """
            <OutlinedCard style="fillMaxWidth()">
                <ListItem id="${item.id}" headline="${ShowcaseFixtures.xmlEscape(item.headline)}" supporting="${ShowcaseFixtures.xmlEscape(item.supporting)}" overline="${item.category.uppercase()}">
                    <Icon template="leadingContent" name="${item.icon}" tint="#b45309" contentDescription="${ShowcaseFixtures.xmlEscape(item.headline)}" />
                    <Surface template="trailingContent" color="#fef3c7" shape="CircleShape">
                        <Text textStyle="labelSmall" fontWeight="Bold" color="#92400e" style="padding(horizontal = 8.dp, vertical = 4.dp)">${item.badge}</Text>
                    </Surface>
                </ListItem>
            </OutlinedCard>
            """.trimIndent()
        }

        val gridTilesMarkup = visibleItems.joinToString("\n") { item ->
            """
            <ElevatedCard style="fillMaxWidth()">
                <Column spacing="6.dp" style="fillMaxWidth().padding(14.dp)">
                    <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                        <Icon name="${item.icon}" tint="#b45309" contentDescription="${ShowcaseFixtures.xmlEscape(item.headline)}" />
                        <Text textStyle="labelSmall" fontWeight="Bold" color="#b45309">${item.badge}</Text>
                    </Row>
                    <Text textStyle="titleSmall" fontWeight="Bold">${ShowcaseFixtures.xmlEscape(item.headline)}</Text>
                    <Text textStyle="bodySmall" color="#64748b" maxLines="2" overflow="Ellipsis">${ShowcaseFixtures.xmlEscape(item.supporting)}</Text>
                </Column>
            </ElevatedCard>
            """.trimIndent()
        }

        val bodyCollectionMarkup = if (selectedTabIndex == 2) {
            """
            <LazyVerticalGrid columns="2" spacing="10.dp" horizontalSpacing="10.dp" contentPadding="16.dp" style="fillMaxWidth().weight(1f)">
                $gridTilesMarkup
            </LazyVerticalGrid>
            """.trimIndent()
        } else {
            """
            <LazyColumn spacing="8.dp" contentPadding="16.dp" style="fillMaxWidth().weight(1f)">
                $listRowsMarkup
            </LazyColumn>
            """.trimIndent()
        }

        val filterLabel = if (filterOnlyCore) "Filter: Core Only (${visibleItems.size})" else "Filter: All (${visibleItems.size})"

        return """
            <!doctype jetpack+vml>
            <vml>
                <head>
                    <title>Lists, Tabs &amp; Grids</title>
                </head>
                <body>
                    <Column spacing="0.dp" style="fillMaxSize()">
                        <Column spacing="8.dp" style="fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 10.dp)">
                            <Row spacing="10.dp" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Icon name="List" tint="#b45309" contentDescription="Collections" />
                                <Text textStyle="headlineSmall" fontWeight="Bold" style="weight(1f)">Lists, Tabs &amp; Grids</Text>
                                <FilterChip id="btn-collections-filter" selected="$filterOnlyCore" label="$filterLabel">
                                    <Icon template="leadingIcon" name="FilterList" contentDescription="Filter" />
                                </FilterChip>
                            </Row>
                            <Text textStyle="bodySmall" color="#64748b">SecondaryTabRow + LazyRow highlights + virtualized LazyColumn ListItems and 2-column LazyVerticalGrid.</Text>
                        </Column>

                        <SecondaryTabRow id="collections-tabs" selectedTabIndex="$selectedTabIndex" style="fillMaxWidth()">
                            <Tab id="tab-collections-all" selected="${selectedTabIndex == 0}" text="All List" icon="List" />
                            <Tab id="tab-collections-core" selected="${selectedTabIndex == 1}" text="Core UI" icon="Layers" />
                            <Tab id="tab-collections-grid" selected="${selectedTabIndex == 2}" text="2-Col Grid" icon="AutoAwesome" />
                        </SecondaryTabRow>

                        <LazyRow spacing="10.dp" contentPadding="12.dp" style="fillMaxWidth()">
                            <Surface color="#fef3c7" shape="RoundedCornerShape(12.dp)">
                                <Row spacing="6.dp" verticalAlignment="CenterVertically" style="padding(horizontal = 12.dp, vertical = 8.dp)">
                                    <Icon name="Bolt" tint="#b45309" contentDescription="Fast" />
                                    <Text textStyle="labelLarge" color="#78350f">Virtualized LazyRow</Text>
                                </Row>
                            </Surface>
                            <Surface color="#e0e7ff" shape="RoundedCornerShape(12.dp)">
                                <Row spacing="6.dp" verticalAlignment="CenterVertically" style="padding(horizontal = 12.dp, vertical = 8.dp)">
                                    <Icon name="Brush" tint="#4338ca" contentDescription="Styled" />
                                    <Text textStyle="labelLarge" color="#312e81">Material 3 ListItem</Text>
                                </Row>
                            </Surface>
                            <Surface color="#dcfce7" shape="RoundedCornerShape(12.dp)">
                                <Row spacing="6.dp" verticalAlignment="CenterVertically" style="padding(horizontal = 12.dp, vertical = 8.dp)">
                                    <Icon name="CheckCircle" tint="#15803d" contentDescription="Slots" />
                                    <Text textStyle="labelLarge" color="#14532d">Named Template Slots</Text>
                                </Row>
                            </Surface>
                        </LazyRow>

                        $bodyCollectionMarkup
                    </Column>
                </body>
            </vml>
        """.trimIndent()
    }

    // MARK: - 10. Shapes, Colors & Effects (/graphics)

    val graphicsAndEffectsVML: String = """
        <!doctype jetpack+vml>
        <vml>
            <head>
                <title>Shapes, Colors &amp; Effects</title>
            </head>
            <body>
                <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
                    <Column spacing="6.dp" style="fillMaxWidth()">
                        <Row spacing="10.dp" verticalAlignment="CenterVertically">
                            <Icon name="Palette" tint="#db2777" contentDescription="Graphics" />
                            <Text textStyle="headlineSmall" fontWeight="Bold">Shapes, Colors &amp; Effects</Text>
                        </Row>
                        <Text textStyle="bodyMedium" color="#64748b">Declarative Compose shapes, multi-stop Brush gradients, live interactive rotation/scale/opacity transforms, color swatches, and layered surface elevations.</Text>
                    </Column>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Declarative Shapes</Text>
                            <Row spacing="14.dp" verticalAlignment="CenterVertically" horizontalArrangement="SpaceEvenly" style="fillMaxWidth()">
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                    <Rectangle fill="#4f46e5" style="size(48.dp)" />
                                    <Text textStyle="labelSmall" color="#64748b">Rectangle</Text>
                                </Column>
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                    <RoundedRectangle cornerRadius="14.dp" fill="#db2777" style="size(48.dp)" />
                                    <Text textStyle="labelSmall" color="#64748b">Rounded</Text>
                                </Column>
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                    <Circle fill="#0ea5e9" stroke="#0369a1" strokeWidth="2.dp" style="size(48.dp)" />
                                    <Text textStyle="labelSmall" color="#64748b">Circle</Text>
                                </Column>
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                    <Capsule fill="#10b981" style="width(72.dp).height(34.dp)" />
                                    <Text textStyle="labelSmall" color="#64748b">Capsule</Text>
                                </Column>
                            </Row>
                            <HorizontalDivider />
                            <Row spacing="14.dp" verticalAlignment="CenterVertically" horizontalArrangement="SpaceEvenly" style="fillMaxWidth()">
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                    <Circle stroke="#7c3aed" strokeWidth="3.dp" style="size(44.dp)" />
                                    <Text textStyle="labelSmall" color="#64748b">Stroke Circle</Text>
                                </Column>
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                    <RoundedRectangle cornerRadius="12.dp" stroke="#ea580c" strokeWidth="3.dp" style="size(44.dp)" />
                                    <Text textStyle="labelSmall" color="#64748b">Stroke Rect</Text>
                                </Column>
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                    <Capsule stroke="#0d9488" strokeWidth="3.dp" style="width(72.dp).height(32.dp)" />
                                    <Text textStyle="labelSmall" color="#64748b">Stroke Pill</Text>
                                </Column>
                            </Row>
                        </Column>
                    </ElevatedCard>

                    <ElevatedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">
                                <Text textStyle="titleMedium" fontWeight="Bold">Visual Effects Playground</Text>
                                <OutlinedButton id="btn-gfx-reset">Reset</OutlinedButton>
                            </Row>
                            <Box contentAlignment="Center" style="fillMaxWidth().height(156.dp)">
                                <Box id="gfx-fx-card" contentAlignment="Center" style="width(220.dp).height(112.dp).rotate(0f).scale(1f).alpha(1f).shadow(elevation = 8.dp, shape = RoundedCornerShape(18.dp)).background(Brush.linearGradient([#4f46e5, #9333ea, #db2777]), RoundedCornerShape(18.dp)).padding(16.dp)">
                                    <Column spacing="4.dp" horizontalAlignment="CenterHorizontally">
                                        <Icon name="Palette" tint="#ffffff" contentDescription="Effect preview" />
                                        <Text textStyle="titleSmall" fontWeight="Bold" color="#ffffff">Live Effect Preview</Text>
                                        <Text textStyle="bodySmall" color="#f5d0fe" textAlign="Center">Adjust rotation, scale &amp; alpha.</Text>
                                    </Column>
                                </Box>
                            </Box>
                            <Column spacing="4.dp" style="fillMaxWidth()">
                                <Row horizontalArrangement="SpaceBetween" style="fillMaxWidth()">
                                    <Text textStyle="labelMedium" fontWeight="SemiBold">Rotation</Text>
                                    <Text id="gfx-rotation-val" fontFamily="Monospace" textStyle="labelMedium" color="#db2777">0°</Text>
                                </Row>
                                <Slider id="gfx-rotation-slider" value="0" min="-180" max="180" step="15" style="fillMaxWidth()" />
                            </Column>
                            <Column spacing="4.dp" style="fillMaxWidth()">
                                <Row horizontalArrangement="SpaceBetween" style="fillMaxWidth()">
                                    <Text textStyle="labelMedium" fontWeight="SemiBold">Scale</Text>
                                    <Text id="gfx-scale-val" fontFamily="Monospace" textStyle="labelMedium" color="#db2777">100%</Text>
                                </Row>
                                <Slider id="gfx-scale-slider" value="100" min="60" max="125" step="5" style="fillMaxWidth()" />
                            </Column>
                            <Column spacing="4.dp" style="fillMaxWidth()">
                                <Row horizontalArrangement="SpaceBetween" style="fillMaxWidth()">
                                    <Text textStyle="labelMedium" fontWeight="SemiBold">Opacity (alpha)</Text>
                                    <Text id="gfx-alpha-val" fontFamily="Monospace" textStyle="labelMedium" color="#db2777">100%</Text>
                                </Row>
                                <Slider id="gfx-alpha-slider" value="100" min="20" max="100" step="5" style="fillMaxWidth()" />
                            </Column>
                        </Column>
                    </ElevatedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Brush Gradients &amp; Color Swatches</Text>
                            <Box contentAlignment="Center" style="fillMaxWidth().height(76.dp).shadow(elevation = 6.dp, shape = RoundedCornerShape(16.dp)).background(Brush.linearGradient([#4f46e5, #db2777, #f59e0b]), RoundedCornerShape(16.dp))">
                                <Text textStyle="titleMedium" fontWeight="Bold" color="#ffffff">Multi-Stop Linear Gradient</Text>
                            </Box>
                            <Box contentAlignment="Center" style="fillMaxWidth().height(64.dp).background(Brush.linearGradient([#0ea5e9, #10b981, #84cc16]), RoundedCornerShape(16.dp))">
                                <Text textStyle="titleSmall" fontWeight="Bold" color="#ffffff">Aurora Spectrum Brush</Text>
                            </Box>
                            <Row spacing="10.dp" style="fillMaxWidth()">
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally" style="weight(1f)">
                                    <RoundedRectangle cornerRadius="10.dp" fill="#2563eb" style="fillMaxWidth().height(40.dp)" />
                                    <Text textStyle="labelSmall" fontFamily="Monospace">#2563eb</Text>
                                </Column>
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally" style="weight(1f)">
                                    <RoundedRectangle cornerRadius="10.dp" fill="#db2777" style="fillMaxWidth().height(40.dp)" />
                                    <Text textStyle="labelSmall" fontFamily="Monospace">#db2777</Text>
                                </Column>
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally" style="weight(1f)">
                                    <RoundedRectangle cornerRadius="10.dp" fill="#10b981" style="fillMaxWidth().height(40.dp)" />
                                    <Text textStyle="labelSmall" fontFamily="Monospace">#10b981</Text>
                                </Column>
                                <Column spacing="4.dp" horizontalAlignment="CenterHorizontally" style="weight(1f)">
                                    <RoundedRectangle cornerRadius="10.dp" fill="#f59e0b" style="fillMaxWidth().height(40.dp)" />
                                    <Text textStyle="labelSmall" fontFamily="Monospace">#f59e0b</Text>
                                </Column>
                            </Row>
                        </Column>
                    </OutlinedCard>

                    <OutlinedCard style="fillMaxWidth()">
                        <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">
                            <Text textStyle="titleMedium" fontWeight="Bold">Static Transform &amp; Elevation Tiles</Text>
                            <Row spacing="14.dp" horizontalArrangement="SpaceEvenly" verticalAlignment="CenterVertically" style="fillMaxWidth().padding(vertical = 8.dp)">
                                <Box contentAlignment="Center" style="size(64.dp).rotate(12f).background(#6366f1, RoundedCornerShape(12.dp))">
                                    <Text textStyle="labelSmall" fontWeight="Bold" color="#ffffff">rotate</Text>
                                </Box>
                                <Box contentAlignment="Center" style="size(64.dp).scale(1.1f).background(#ec4899, RoundedCornerShape(12.dp))">
                                    <Text textStyle="labelSmall" fontWeight="Bold" color="#ffffff">scale</Text>
                                </Box>
                                <Box contentAlignment="Center" style="size(64.dp).alpha(0.55f).background(#0ea5e9, RoundedCornerShape(12.dp))">
                                    <Text textStyle="labelSmall" fontWeight="Bold" color="#ffffff">alpha</Text>
                                </Box>
                                <Box contentAlignment="Center" style="size(64.dp).shadow(elevation = 8.dp, shape = CircleShape).background(#10b981, CircleShape)">
                                    <Text textStyle="labelSmall" fontWeight="Bold" color="#ffffff">shadow</Text>
                                </Box>
                            </Row>
                        </Column>
                    </OutlinedCard>
                </Column>
            </body>
        </vml>
    """.trimIndent()
}
