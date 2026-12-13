# Fyre Jetpack

A native Jetpack Compose Material 3 runtime for **VML (`text/jetpack+vml`)** and **View Style Sheets (`text/jetpack+vss` & `text/vss`)** on Android.

Fyre Jetpack translates live server-driven VML trees, atomic `RenderOp` diffs, and VSS 1.0 Core stylesheets into reactive Material 3 Compose UIs across Android phones, tablets, foldables, Wear OS, Android TV, and Android XR.

## Modules

| Module | Description |
| --- | --- |
| **`:fyre-bridge`** | Pure-JVM host protocol (`FyreEngineHost`), `RenderCommit` / `RenderOp` wire types, `FyreControlState`, `FyreClientProfile` (RFC 9110 `Accept: text/jetpack+vml`), `GeometrySnapshot`, `LocalVMLParser`, `LocalVSSEngine`, and `LocalVMLMockHost`. |
| **`:fyre-jetpack`** | Jetpack Compose Material 3 runtime (`FyreEngine`, `FyreTabSession`, `FyreView`, `FyreNodeStore`, `FyreElementRegistry`, `ModifierSyntaxParser`, LRU-cached `ModifierParser`, 4-tier `FyreLifecycleTemplateStore`, `FyreFontRegistry`, and `FyreDiagnostics`). |
| **`:fyre-showcase-kit`** | Interactive 12-screen Material 3 showcase (`ShowcaseRoute`, `ShowcaseController`, `ShowcaseRootView`, VML fixtures, and external `/styles/tokens.vss` + `/styles/jetpack.vss` stylesheets). |
| **`:app`** | Edge-to-edge Android application (`MainActivity`) mounting `ShowcaseRootView` with `--es route <path>` deep-link support. |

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
                            <Text textStyle="bodyMedium" color="#64748b">Rendered natively with Jetpack Compose Material 3.</Text>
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

## Running & Testing

Use `./scripts/run-showcase.sh` (auto-detects Android Studio's JBR and `~/Library/Android/sdk`):

```bash
# Run all unit & Robolectric Compose UI tests
./scripts/run-showcase.sh test

# Assemble the debug Android APK
./scripts/run-showcase.sh build

# Boot emulator (if needed), install APK, and launch the showcase
./scripts/run-showcase.sh emulator
./scripts/run-showcase.sh emulator --route /vss
./scripts/run-showcase.sh emulator --route /lifecycle
```

Or invoke Gradle directly:

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
    ./gradlew :fyre-bridge:test :fyre-jetpack:testDebugUnitTest :fyre-showcase-kit:testDebugUnitTest :app:assembleDebug --no-daemon
```

## Documentation

- [VML Jetpack Dialect Reference](docs/vml-jetpack-dialect.md) — `text/jetpack+vml` markup, Material 3 element catalog, template slots, form state, and `<head>` lifecycle templates.
- [VSS Jetpack Dialect Reference](docs/vss-jetpack-dialect.md) — `text/jetpack+vss` & `text/vss` cascade layers, `@import`, `@media`, `@supports`, `&` nesting, `var()`, `attr()`, `reset;`, and Jetpack Compose modifiers.
