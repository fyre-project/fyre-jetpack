# VML Jetpack Dialect (`text/jetpack+vml`)

> **Canonical Specification:** [VML 2.0 Specification (`fyre-project/vml-spec`)](https://github.com/fyre-project/vml-spec)

Fyre Jetpack implements **VML 2.0** normalized under the **`jetpack`** dialect:

- **Media Type:** `text/jetpack+vml` (legacy alias `application/jetpack+vml`)
- **Doctype:** `<!doctype jetpack+vml>`
- **Case Sensitivity:** Exact XML case-sensitive tags (`Column`, `ElevatedCard`, `OutlinedTextField`) and attributes (`verticalArrangement`, `textStyle`, `fontWeight`).

## Document Structure

```xml
<!doctype jetpack+vml>
<vml>
    <head>
        <title>Screen Title</title>
        <link rel="stylesheet" type="text/jetpack+vss" href="/styles/jetpack.vss" />
        <FontFace family="FyreEditorial" src="https://fonts.fyre.local/editorial.ttf" weight="400" style="normal" display="swap" />
    </head>
    <body>
        <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">
            <Text textStyle="headlineSmall" fontWeight="Bold">Hello Jetpack</Text>
        </Column>
    </body>
</vml>
```

`<FontFace>` declarations work both inside `<head>` and inline inside `<body>`, registering remote `.ttf`/`.otf`/`.ttc` binaries via `FyreFontRegistry` with automatic disk caching and reactive Compose recomposition (`FyreFontRegistry.isLoaded(family)`, `loadNow(descriptor, baseURL)`, `clearRemoteFonts()`).

## RFC 9110 Device Negotiation (`Accept`)

`FyreView` automatically synchronizes live Android configuration into `FyreClientProfile` and sends:

```text
Accept: text/jetpack+vml; target=android; os=15.0; input=touch; spatial=none; orientation=portrait; h-size=compact; v-size=regular; scale=3; gamut=p3; color-scheme=light; ...
```

Supported `target` values: `android`, `tablet`, `foldable`, `wear-os`, `android-tv`, `android-xr`.

## Built-In Element Catalog (`FyreElementRegistry.standard()`)

### Layout, Surfaces & Modals
`Column`, `Row`, `Box`, `Spacer`, `FlowRow`, `FlowColumn`, `Surface`, `Card`, `ElevatedCard`, `OutlinedCard`, `HorizontalDivider`, `VerticalDivider`, `Scaffold`, `TopAppBar`, `CenterAlignedTopAppBar`, `NavigationBar`, `NavigationBarItem`, `NavigationRail`, `NavigationRailItem`, `FloatingActionButton`, `ExtendedFloatingActionButton`, `ModalBottomSheet`, `FullScreenDialog`.

### Collections & Navigation
`LazyColumn`, `LazyRow`, `LazyVerticalGrid`, `LazyHorizontalGrid`, `ListItem`, `TabRow`, `SecondaryTabRow`, `Tab`, `GroupBox`, `Section`.

### Text, Fonts, Media & Shapes
`Text`, `FontFace`, `Icon`, `Image`, `AsyncImage`, `Rectangle`, `RoundedRectangle`, `Circle`, `Capsule`.

### Controls, Chips & Indicators
`Button`, `FilledTonalButton`, `OutlinedButton`, `TextButton`, `ElevatedButton`, `IconButton`, `TextField`, `OutlinedTextField`, `Switch`, `Checkbox`, `RadioButton`, `Slider`, `FilterChip`, `AssistChip`, `InputChip`, `SuggestionChip`, `LinearProgressIndicator`, `CircularProgressIndicator`, `Badge`, `BadgedBox`, `DropdownMenu`, `DropdownMenuItem`.

### Motion & Transitions
`AnimatedBox`, `KeyframeAnimator`, `PhaseAnimator`, `AnimatedCounter`, `AnimatedVisibility`, `Crossfade`, `AnimatedContent`.

## Rich `<Text>` Features

`<Text>` supports native Jetpack Compose `AnnotatedString` composition, inline Markdown, numeric/date formatters, and OpenType tabular figures:

- **Inline Markdown:** `markdown="Native **AnnotatedString** renders *italics*, **bold**, ~~strike~~, \`code\`, and [Links](https://developer.android.com/compose)."`
- **Nested Inline Spans & Baseline Icons:** Nest `<Text>` and `<Icon>` children directly inside `<Text>` for mixed weights, colors, fonts, decorations, and baseline-aligned vector icons.
- **Formatters:** `format="currency|percent|number"`, `currencyCode="USD"`, `value="1249.95"`.
- **ISO-8601 Dates:** `date="2026-12-12T20:00:00Z"`, `dateStyle="date|time|relative|datetime"`.
- **Tabular Figures:** `tabularFigures="true"` sets `fontFeatureSettings = "tnum"`.

## Motion & Animation Elements

- **`<AnimatedBox>`:** Animates `offsetX`, `offsetY`, `scale`, `rotationZ`, `rotationY`, `cameraDistance`, `alpha`, `width`, `height`, `cornerRadius`, `backgroundColor`, and `padding` with `durationMillis`, `delayMillis` (true coroutine stagger support), and `animationSpec="linear|bezier|smooth|bouncy|underdamped|spring(damping,stiffness)"`.
- **`<KeyframeAnimator>`:** Multi-track keyframe choreography triggered when `trigger="..."` changes (`preset="bounce|spin|shake"`, `durationMillis="900"`).
- **`<PhaseAnimator>`:** Continuous 120Hz on-device motion loops (`mode="pulse|orbit|breathe|wave"`, `playing="true|false"`, `durationMillis="1600"`).
- **`<AnimatedCounter>`:** Direction-aware rolling numeric odometer (`value="128"`, `fontSize`, `fontWeight`, `color`, `durationMillis`).
- **`<AnimatedVisibility>`, `<Crossfade>`, `<AnimatedContent>`:** Declarative visibility and keyed state transitions.

## Modals & History Navigation

- **`<ModalBottomSheet id="..." open="false">`** and **`<FullScreenDialog id="..." open="false">`**: Render declarative native overlays when `open="true"` and dispatch `CustomEvent(node, "dismiss")` when dismissed by scrim tap, swipe, or system back press.
- **`FyreTabSession` History API:** Track stack depth via `session.historyDepth`, step with `session.goBack()` / `session.goForward()` / `session.goHistory(delta)`, or unwind straight to root with `session.popToRoot()`.

## Named Template Slots

Multi-slot Material 3 composables accept direct child elements marked with `template="<slotName>"`:

```xml
<ListItem headline="VSS 1.0 Cascade" supporting="@layer, var(), attr(), @media &amp; @supports">
    <Icon template="leadingContent" name="Brush" tint="#4f46e5" />
    <Badge template="trailingContent" text="Live" />
</ListItem>
```

`<AsyncImage>` supports `template="loading"` (or `placeholder` / `phase.empty`) and `template="error"` (or `phase.failure`) fallback slots backed by `FyreImageLoader` and `FyreImageResourceFetcher`.

## VML §5 `<head>` Lifecycle Templates

Direct children of `<head>` carrying `template="launch|connecting|disconnected|error"` override lower tiers in the 4-tier cascade (Tier 1 Live Remote → Tier 2 Per-Origin Disk Cache → Tier 3 App-Bundled → Tier 4 Built-in Material 3 Fallback).

Lifecycle templates support zero-JS declarative hooks:
- `<Text context="errorMessage|statusCode|failedURL" />`
- `<Button action="retry|reload|back">`
- `presentation="automatic|overlay|replace"`

## Fault Isolation & Structured Diagnostics

Unknown tags (`FYRE-TAG-001`), casing typos (`FYRE-TAG-002`, e.g., `<column>` → suggests `<Column>`), invalid modifiers (`FYRE-MOD-001`, `FYRE-MOD-002`, `FYRE-MOD-004`), font load failures (`FYRE-FONT-001`), and non-finite/inverted control ranges (`FYRE-ATTR-001`) degrade cleanly while recording structured `FyreDiagnostics` entries.
