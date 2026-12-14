# FyreStarter — Minimal Jetpack Compose Fyre Client Example

`Example/FyreStarter` is a minimal, self-contained Android application module demonstrating how to build a production Fyre native client on Jetpack Compose (`text/jetpack+vml` & `text/jetpack+vss`).

## What It Demonstrates

1. **4-Tier Lifecycle Templates (`<head>`)**:
   - `<Column template="launch">` for cold-start launch chrome
   - `<Column template="connecting">` while fetching initial VML
   - `<Column template="disconnected">` when offline with no cached route
   - `<Column template="error">` with declarative `<Text context="errorMessage"/>` and `<Button action="retry"/>`
2. **Offline Reachability & Cache**:
   - `FyreReachabilityMonitor.forContext(context)` wired into `FyreView(..., reachabilityMonitor = monitor, autoReloadOnReconnect = true)`
   - Route marked `cache="offline"` persists through `FyreLifecycleTemplateStore` (`schemaVersion = 1` JSON envelope)
   - Non-blocking `FyreOfflineBannerView` when connectivity drops
3. **RFC 9110 `Accept: text/jetpack+vml` Content Negotiation**:
   - `/profile` negotiates per-device target (`android`, `tablet`, `foldable`, `wear-os`, `android-tv`, `android-xr`) using `FyreClientProfile`
4. **Atomic `RenderOp` Interactivity**:
   - Counter increment/decrement updates a single text node via `host.emitOps(...)` without re-parsing the document
5. **Strict Privacy Isolation**:
   - Requests zero location, motion, or notification permissions; opt-in modules (`:fyre-location`, `:fyre-motion`, `:fyre-notifications`) are only added when an app explicitly needs them.

## Building & Testing

From the repository root:

```bash
./gradlew :fyre-starter:testDebugUnitTest :fyre-starter:assembleDebug
```
