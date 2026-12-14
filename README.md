<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/fyre-project/fyre-brand/main/svg/fyre-lockup-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="https://raw.githubusercontent.com/fyre-project/fyre-brand/main/svg/fyre-lockup-light.svg" />
    <img alt="fyre" src="https://raw.githubusercontent.com/fyre-project/fyre-brand/main/svg/fyre-lockup-dark.svg" height="64" />
  </picture>
</p>

# Fyre Jetpack

A native Jetpack Compose Material 3 runtime for **VML 2.1.0 (`text/jetpack+vml`)** and **View Style Sheets 1.1.0 (`text/jetpack+vss` & `text/vss`)** on Android, conforming to **`client-spec v1.2.0`** and backed by **`crane-mock v0.3.0`** (16 KB ELF page-aligned Android `.so` + macOS/Linux JVM JNI libraries).

Fyre Jetpack translates live server-driven VML trees, atomic `RenderOp` diffs, and VSS 1.1.0 Core stylesheets into reactive Material 3 Compose UIs with strictly unidirectional data flow (`InputEvent` tags `0..6` only — no client-side two-way DOM attribute writebacks).

## Modules

| Module | Description |
| --- | --- |
| **`:fyre-bridge`** | JVM/Android host protocol (`FyreEngineHost`), bounded `RenderCommit` / `RenderOp` wire codec (`FYRE_WIRE_V1`), `FyreControlState`, `FyreClientProfile` (RFC 9110 `Accept: text/jetpack+vml`), lock-guarded `GeometrySnapshot`, `LocalVMLParser`, `LocalVSSEngine`, `LocalVMLMockHost`, and `ProgrammaticMockHost` backed by [`crane-mock`](https://github.com/fyre-project/crane-mock) `v0.3.0` via JNI. |
| **`:fyre-jetpack`** | Jetpack Compose Material 3 runtime AAR (bundling 16 KB aligned `arm64-v8a` & `x86_64` `libcrane_mock.so` with zero dangerous Android permissions): `FyreEngine`, `FyreTabSession`, `FyreView`, atomic `FyreNodeStore`, `FyreElementRegistry`, bounded `ModifierSyntaxParser`, LRU-cached `ModifierParser`, `SafeAttributes` URL sanitizer, origin-keyed 4-tier `FyreLifecycleTemplateStore`, `FyreFontRegistry`, `FyreImageLoader`, rich `<Text>`, Compose animation views, `FullScreenDialog` / `ModalBottomSheet`, and 23-code `FyreDiagnostics`. |
| **`:fyre-location`**, **`:fyre-motion`**, **`:fyre-notifications`** | Opt-in privacy-isolated Layer-3 capability modules (`fyre.geolocation`, `fyre.motion`, `fyre.notifications`) so core `:fyre-jetpack` never pulls dangerous permissions. |
| **`:fyre-showcase-kit`** | Interactive **16-screen multi-device Material 3 showcase** (`ShowcaseRoute`, `ShowcaseController`, `ShowcaseViewModel`, adaptive `ShowcaseRootView`, 10-foot `TvShowcaseRootView`, circular OLED `WearShowcaseRootView`, spatial `XrShowcaseRootView`, VML fixtures, procedural `ShowcaseImageResourceFetcher`, Google Fonts live loader, and external `/styles/tokens.vss` + `/styles/jetpack.vss` stylesheets). |
| **`:app`** | Multi-device Android application (`MainActivity`, `dev.fyre.showcase`) retaining its live `ShowcaseController` across configuration changes via `ShowcaseViewModel`, with `--es route <path>` deep-link support. |
| **`:app-wear`** | Standalone Wear OS application (`WearMainActivity`, `dev.fyre.showcase.wear`) mounting `WearShowcaseRootView` with circular OLED bezel safety and `ShowcaseViewModel` retention. |
| **`:fyre-starter`** (`Example/FyreStarter`) | Minimal standalone Android starter app with `FyreStarterViewModel` configuration-change session preservation. |

## 16-Screen Showcase Catalog

| Section | Route | Screen |
| --- | --- | --- |
| **Getting Started** | `/counter` | Counter & Live Diffs |
| | `/device-native` | Device Native (`Accept: text/jetpack+vml`) |
| | `/typography` | Typography, Web Fonts & Formatters (local + live HTTPS Google Fonts `.ttf`, inline spans, Markdown, formatters & dates) |
| | `/vss` | View Style Sheets (VSS) |
| **Controls & Input** | `/buttons` | Buttons, Chips & Menus |
| | `/forms` | Form Controls |
| | `/indicators` | Indicators & States |
| **Layout & Collections** | `/layout` | Stacks, Grids & Adaptive |
| | `/collections` | Lists, Tabs & Grids |
| **Drawing & Media** | `/graphics` | Shapes, Colors & Effects |
| | `/animations` | Animations & Motion (5-curve race, wave stagger, 3D flip, hero morph, `KeyframeAnimator`, `PhaseAnimator`, `AnimatedCounter`, `AnimatedVisibility`, `Crossfade`) |
| | `/media` | Images, Icons & AsyncImage (24 Material Icons, procedural PNG `AsyncImage` loading/success/404 error slots, `ContentScale`) |
| **Navigation & Runtime** | `/navigation` | Navigation, Sheets & Dialogs (history push/back/`popToRoot`, `ModalBottomSheet`, `FullScreenDialog`, Alert/Confirm/Prompt) |
| | `/lifecycle` | Lifecycle & PWA |
| | `/resiliency` | Resiliency & Diagnostics |
| | `/benchmark` | Live Burst Benchmark (200-op bursts & p50/p95 telemetry) |

## Quick Start

### Rendering `text/jetpack+vml` & `text/jetpack+vss`

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreView

@Composable
fun HelloFyreScreen() {
    val engine = remember {
        val host = LocalVMLMockHost()
        host.registerStylesheet(
            pathOrURL = "/styles/tokens.vss",
            vss = """
                @layer tokens {
                    :root { --brand: #4f46e5; --pad: 16; }
                }
            """.trimIndent(),
            contentType = "text/vss",
        )
        host.registerStylesheet(
            pathOrURL = "/styles/app.vss",
            vss = """
                @import url("/styles/tokens.vss") layer(tokens);
                @layer tokens, components;
                @layer components {
                    .hero-card {
                        fillMaxWidth();
                        background(#ffffff, RoundedCornerShape(16.dp));
                        padding(var(--pad));
                    }
                    .hero-btn {
                        containerColor(var(--brand));
                        contentColor(Color.White);
                    }
                }
            """.trimIndent(),
            contentType = "text/jetpack+vss",
        )
        host.registerRoute(
            "/hello",
            """
            <!doctype jetpack+vml>
            <vml>
                <head>
                    <title>Hello Fyre</title>
                    <link rel="stylesheet" type="text/jetpack+vss" href="/styles/app.vss" />
                </head>
                <body>
                    <Column spacing="16.dp" style="fillMaxSize().padding(20.dp)">
                        <Column class="hero-card" spacing="8.dp">
                            <Text textStyle="headlineSmall" fontWeight="Bold">Hello from Fyre Jetpack</Text>
                            <Text markdown="Rendered natively with **Jetpack Compose** *Material 3*." color="#64748b" />
                            <Button id="btn-greet" class="hero-btn">Tap Me</Button>
                        </Column>
                    </Column>
                </body>
            </vml>
            """.trimIndent(),
        )
        FyreEngine(host = host)
    }

    FyreView(url = "https://app.fyre.local/hello", engine = engine)
}
```

## Form-Factor Scope (Phone, Tablet, Foldable, Wear OS, Android TV, Android XR)

Core `:fyre-jetpack` renders all VML elements using standard **Jetpack Compose Material 3** (`androidx.compose.material3`) and **Foundation** APIs, and negotiates canonical RFC 9110 `Accept` targets (`android`, `tablet`, `foldable`, `wear-os`, `android-tv`, `android-xr`) along with live `@media (target: ...)` reactivity:

- **Phone, Tablet & Foldable (Production Material 3):** Full adaptive navigation drawer (`ModalNavigationDrawer` / `PermanentNavigationDrawer`), foldable posture detection (`flat` / `folded` / `unfolded`), edge-to-edge safe-area & IME physical TRBL `CSSEnv`, and `ViewModel`-backed session retention across configuration changes.
- **Wear OS (`target=wear-os` — Material 3 Circular Shell):** Tested and supported via `WearShowcaseRootView` (`:app-wear`) with round-screen bezel insets, pure-black OLED Material 3 color scheme, compact scale density, and a `1024×1024` Wear image cap in `FyreImageLoader`. *Scope note:* `:fyre-jetpack` does **not** currently link `androidx.wear.compose` (e.g., `ScalingLazyColumn`, `TimeText`, rotary RSB input); Wear OS renders through standard Material 3 Compose components inside a circular-safe shell.
- **Android TV (`target=android-tv` — Material 3 10-Foot Shell):** Tested and supported via `TvShowcaseRootView` (`:app`, `LEANBACK_LAUNCHER`), 10-foot overscan-safe margins, high-contrast D-pad focus rings, and `KEYCODE_DPAD_CENTER` (`Key.DirectionCenter`) → `InputEvent.Activate` mapping in `NodeView`. *Scope note:* `:fyre-jetpack` does **not** currently link `androidx.tv:tv-material`; TV renders through standard Material 3 Compose components with focus/D-pad handling.
- **Android XR (`target=android-xr` — Material 3 Floating-Panel Preview Shell):** Supported via `XrShowcaseRootView` with `target=android-xr` negotiation and floating-glass Material 3 panels. *Scope note:* `:fyre-jetpack` does **not** currently link `androidx.xr.compose` spatial scene/Subspace APIs; XR currently runs as a 2D spatial-styled window shell.

## Multi-Device Launcher & Conformance Verification

Use `./scripts/run-showcase.sh` (auto-detects Android Studio's JBR and `~/Library/Android/sdk`) to build, test, and launch across device targets, or `./scripts/run-tck-adapter.sh` to run the cross-client `fyre-tck` conformance suite:

| Target | Command | Default AVD | Module / APK | UI Shell |
| --- | --- | --- | --- | --- |
| **Phone** | `./scripts/run-showcase.sh phone [--route /vss]` | `dine_pixel_8` | `:app` | Compact Material 3 `ModalNavigationDrawer` + `TopAppBar` |
| **Tablet** | `./scripts/run-showcase.sh tablet [--route /vss]` | `fyre_tablet` | `:app` | Wide `PermanentNavigationDrawer` split workspace (`>= 840dp`) |
| **Foldable** | `./scripts/run-showcase.sh fold [--route /vss]` | `fyre_fold` | `:app` | Adaptive hinge-aware Material 3 drawer + `target=foldable` |
| **Android TV** | `./scripts/run-showcase.sh tv [--route /vss]` | `fyre_tv` | `:app` | 10-foot overscan-safe Material 3 D-pad focusable `TvShowcaseRootView` |
| **Wear OS Watch** | `./scripts/run-showcase.sh watch [--route /vss]` | `fyre_watch` | `:app-wear` | Circular OLED Material 3 `WearShowcaseRootView` pill picker & detail |
| **Android XR** | `./scripts/run-showcase.sh xr [--route /vss]` | `fyre_xr` | `:app` | Material 3 floating-glass window shell `XrShowcaseRootView` |

```bash
# Run the Fyre TCK conformance suite (wire v0.3.0, store atomicity, URL security, capabilities, VSS)
./scripts/run-tck-adapter.sh

# Run performance benchmarks
./scripts/benchmark.sh

# Inspect all 6 targets, installed AVDs, and active ADB devices
./scripts/run-showcase.sh list

# Run all unit & Robolectric Compose UI tests
./scripts/run-showcase.sh test

# Assemble both debug APKs (:app and :app-wear)
./scripts/run-showcase.sh build
```

Or invoke Gradle directly:

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
    ./gradlew :fyre-bridge:test :fyre-jetpack:testDebugUnitTest :fyre-showcase-kit:testDebugUnitTest :app:assembleDebug :app-wear:assembleDebug --no-daemon
```

## Documentation

### Jetpack Dialect Guides
- [VML Jetpack Dialect Reference](docs/vml-jetpack-dialect.md) — `text/jetpack+vml` markup, Material 3 element catalog, rich `<Text>`, animations, `ModalBottomSheet` / `FullScreenDialog`, template slots, form state, and `<head>` lifecycle templates.
- [VSS Jetpack Dialect Reference](docs/vss-jetpack-dialect.md) — `text/jetpack+vss` & `text/vss` cascade layers, `@import`, `@media`, `@supports`, `&` nesting, `var()`, `attr()`, `reset;`, and Jetpack Compose modifiers.

### Canonical Fyre Specifications & Shared Engine
- [VML 2.0 Specification (`vml-spec`)](https://github.com/fyre-project/vml-spec) — Canonical View Markup Language 2.0 specification and RFC 9110 `Accept` negotiation grammar.
- [VSS 1.0 Specification (`vss-spec`)](https://github.com/fyre-project/vss-spec) — Canonical View Style Sheets 1.0 Core specification (cascade layers, `@import`, `@media`, `@supports`, nesting, `var()`, `attr()`, `reset;`).
- [Fyre Client Architecture Specification (`client-spec`)](https://github.com/fyre-project/client-spec) — Cross-platform native Fyre client protocol, lifecycle templates, and host contract.
- [Crane Mock Engine (`crane-mock`)](https://github.com/fyre-project/crane-mock) — Shared Zig native VML/VSS/MockHost engine powering `:fyre-bridge` via JNI (`libcrane_mock.so` / `libcrane_mock.dylib`).
