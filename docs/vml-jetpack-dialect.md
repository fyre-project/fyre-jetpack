# VML Jetpack Dialect (`text/jetpack+vml`)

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

## RFC 9110 Device Negotiation (`Accept`)

`FyreView` automatically synchronizes live Android configuration into `FyreClientProfile` and sends:

```text
Accept: text/jetpack+vml; target=android; os=15.0; input=touch; spatial=none; orientation=portrait; h-size=compact; v-size=regular; scale=3; gamut=p3; color-scheme=light; ...
```

Supported `target` values: `android`, `tablet`, `foldable`, `wearos`, `androidtv`, `xr`.

## Built-In Element Catalog (`FyreElementRegistry.standard()`)

### Layout & Surfaces
`Column`, `Row`, `Box`, `Spacer`, `FlowRow`, `FlowColumn`, `Surface`, `Card`, `ElevatedCard`, `OutlinedCard`, `HorizontalDivider`, `VerticalDivider`, `Scaffold`, `TopAppBar`, `CenterAlignedTopAppBar`, `NavigationBar`, `NavigationBarItem`, `NavigationRail`, `NavigationRailItem`, `FloatingActionButton`, `ExtendedFloatingActionButton`, `ModalBottomSheet`.

### Collections & Navigation
`LazyColumn`, `LazyRow`, `LazyVerticalGrid`, `LazyHorizontalGrid`, `ListItem`, `TabRow`, `SecondaryTabRow`, `Tab`, `GroupBox`, `Section`.

### Text, Media & Shapes
`Text`, `Icon`, `Image`, `AsyncImage`, `Rectangle`, `RoundedRectangle`, `Circle`, `Capsule`.

### Controls, Chips & Indicators
`Button`, `FilledTonalButton`, `OutlinedButton`, `TextButton`, `ElevatedButton`, `IconButton`, `TextField`, `OutlinedTextField`, `Switch`, `Checkbox`, `RadioButton`, `Slider`, `FilterChip`, `AssistChip`, `InputChip`, `SuggestionChip`, `LinearProgressIndicator`, `CircularProgressIndicator`, `Badge`, `BadgedBox`, `DropdownMenu`, `DropdownMenuItem`.

### Motion & Transitions
`AnimatedVisibility`, `Crossfade`, `AnimatedContent`, `AnimatedBox`.

## Named Template Slots

Multi-slot Material 3 composables accept direct child elements marked with `template="<slotName>"`:

```xml
<ListItem headline="VSS 1.0 Cascade" supporting="@layer, var(), attr(), @media &amp; @supports">
    <Icon template="leadingContent" name="Brush" tint="#4f46e5" />
    <Badge template="trailingContent" text="Live" />
</ListItem>
```

## VML §5 `<head>` Lifecycle Templates

Direct children of `<head>` carrying `template="launch|connecting|disconnected|error"` override lower tiers in the 4-tier cascade (Tier 1 Live Remote → Tier 2 Per-Origin Disk Cache → Tier 3 App-Bundled → Tier 4 Built-in Material 3 Fallback).

Lifecycle templates support zero-JS declarative hooks:
- `<Text context="errorMessage|statusCode|failedURL" />`
- `<Button action="retry|reload|back">`
- `presentation="automatic|overlay|replace"`

## Fault Isolation & Structured Diagnostics

Unknown tags (`FYRE-TAG-001`), casing typos (`FYRE-TAG-002`, e.g., `<column>` → suggests `<Column>`), invalid modifiers (`FYRE-MOD-001`, `FYRE-MOD-002`, `FYRE-MOD-004`), and non-finite control ranges (`FYRE-ATTR-001`) degrade cleanly while recording structured `FyreDiagnostics` entries.
