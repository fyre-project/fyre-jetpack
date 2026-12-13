<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/fyre-project/fyre-brand/main/svg/fyre-lockup-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="https://raw.githubusercontent.com/fyre-project/fyre-brand/main/svg/fyre-lockup-light.svg" />
    <img alt="fyre" src="https://raw.githubusercontent.com/fyre-project/fyre-brand/main/svg/fyre-lockup-dark.svg" height="64" />
  </picture>
</p>

# Fyre Jetpack

A native Jetpack Compose Material 3 runtime for **VML (`text/jetpack+vml`)** and **View Style Sheets (`text/jetpack+vss` & `text/vss`)** on Android.

Fyre Jetpack translates live server-driven VML trees, atomic `RenderOp` diffs, and VSS 1.0 Core stylesheets into reactive Material 3 Compose UIs across Android phones, tablets, foldables, Wear OS, Android TV, and Android XR.

## Modules

| Module | Description |
| --- | --- |
| **`:fyre-bridge`** | JVM/Android host protocol (`FyreEngineHost`), `RenderCommit` / `RenderOp` wire types (`FYRE_WIRE_V1`), `FyreControlState`, `FyreClientProfile` (RFC 9110 `Accept: text/jetpack+vml`), `GeometrySnapshot`, `LocalVMLParser`, `LocalVSSEngine`, `LocalVMLMockHost`, and `ProgrammaticMockHost` backed by the shared Zig [`crane-mock`](https://github.com/fyre-project/crane-mock) engine via JNI. |
| **`:fyre-jetpack`** | Jetpack Compose Material 3 runtime (`FyreEngine`, `FyreTabSession`, `FyreView`, `FyreNodeStore`, `FyreElementRegistry`, `ModifierSyntaxParser`, LRU-cached `ModifierParser`, 4-tier `FyreLifecycleTemplateStore`, `FyreFontRegistry`, `FyreImageLoader`, rich `<Text>` Markdown/inline spans/formatters, Compose animation views, `FullScreenDialog` / `ModalBottomSheet`, and `FyreDiagnostics`). |
| **`:fyre-showcase-kit`** | Interactive **16-screen multi-device Material 3 showcase** at full parity with `liveview-client-swiftui` (`ShowcaseRoute`, `ShowcaseController`, adaptive `ShowcaseRootView`, 10-foot `TvShowcaseRootView`, circular OLED `WearShowcaseRootView`, spatial `XrShowcaseRootView`, VML fixtures, procedural `ShowcaseImageResourceFetcher`, Google Fonts live loader, and external `/styles/tokens.vss` + `/styles/jetpack.vss` stylesheets). |
| **`:app`** | Multi-device Android application (`MainActivity`, `dev.fyre.showcase`) supporting Phone, Tablet, Foldable, Android TV (`LEANBACK_LAUNCHER`), and Android XR with `--es route <path>` deep-link support. |
| **`:app-wear`** | Standalone Wear OS application (`WearMainActivity`, `dev.fyre.showcase.wear`) mounting `WearShowcaseRootView` with circular OLED bezel safety and `--es route <path>` deep-link support. |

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

## Multi-Device Launcher (`./scripts/run-showcase.sh`)

Use `./scripts/run-showcase.sh` (auto-detects Android Studio's JBR and `~/Library/Android/sdk`) to build, test, and launch across all 6 Android device families:

| Target | Command | Default AVD | Module / APK | Tailored UI Shell |
| --- | --- | --- | --- | --- |
| **Phone** | `./scripts/run-showcase.sh phone [--route /vss]` | `dine_pixel_8` | `:app` | Compact Material 3 `ModalNavigationDrawer` + `TopAppBar` |
| **Tablet** | `./scripts/run-showcase.sh tablet [--route /vss]` | `fyre_tablet` | `:app` | Wide `PermanentNavigationDrawer` split workspace (`>= 840dp`) |
| **Foldable** | `./scripts/run-showcase.sh fold [--route /vss]` | `fyre_fold` | `:app` | Adaptive hinge-aware Material 3 drawer + `target=foldable` |
| **Android TV** | `./scripts/run-showcase.sh tv [--route /vss]` | `fyre_tv` | `:app` | 10-foot overscan-safe D-pad focusable `TvShowcaseRootView` |
| **Wear OS Watch** | `./scripts/run-showcase.sh watch [--route /vss]` | `fyre_watch` | `:app-wear` | Circular OLED `WearShowcaseRootView` pill picker & detail |
| **Android XR** | `./scripts/run-showcase.sh xr [--route /vss]` | `fyre_xr` | `:app` | Spatial floating-glass `XrShowcaseRootView` + `spatial=window` |

```bash
# Inspect all 6 targets, installed AVDs, and active ADB devices
./scripts/run-showcase.sh list

# Run all unit & Robolectric Compose UI tests
./scripts/run-showcase.sh test

# Assemble both debug APKs (:app and :app-wear)
./scripts/run-showcase.sh build

# Launch on specific Android device families (emulator is an alias for phone)
./scripts/run-showcase.sh phone
./scripts/run-showcase.sh tablet --route /device-native
./scripts/run-showcase.sh fold --route /layout
./scripts/run-showcase.sh tv --route /animations
./scripts/run-showcase.sh watch --route /counter
./scripts/run-showcase.sh xr --route /device-native
./scripts/run-showcase.sh emulator --route /vss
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
