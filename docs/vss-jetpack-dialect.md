# VSS Jetpack Dialect (`text/jetpack+vss` & `text/vss`)

> **Canonical Specification:** [VSS 1.0 Specification (`fyre-project/vss-spec`)](https://github.com/fyre-project/vss-spec)

Fyre Jetpack implements **VSS 1.0 Core** in `:fyre-bridge` (`LocalVSSParser` & `LocalVSSEngine`, delegated via JNI to [`crane-mock`](https://github.com/fyre-project/crane-mock)) paired with an O(1) per-statement LRU-cached Compose `ModifierParser` in `:fyre-jetpack`.

## Media Types

| Media Type | Purpose |
| --- | --- |
| `text/vss` | Framework-agnostic design tokens (`:root` custom properties, `@media`, `@font-face`) shared verbatim across Jetpack Compose and SwiftUI clients. |
| `text/jetpack+vss` | Jetpack Compose dialect rules emitting Compose `Modifier` calls and Material 3 container/text style statements. Foreign dialects (e.g., `text/swiftui+vss`) are cleanly ignored. |

## Core VSS 1.0 Features

- **`@import url(...) [layer(...)] [supports(...)] [<media-query>];`** — External stylesheet composition with cycle detection and max depth 8.
- **`@layer`** — Explicit cascade layer ordering (`@layer tokens, base, components, utilities;`) with unlayered rules taking highest precedence.
- **CSS Nesting (`&`)** — Compound (`&.compact`, `&[data-pad]`) and descendant (`& .vss-subpanel`) nested rules.
- **Custom Properties (`--token` / `var(--token, fallback)`)** — Inherited down the VML tree and recomputed incrementally on class or media changes.
- **Typed DOM Attributes (`attr(name type(<number>|<length>|<color>|<string>), fallback)`)** — Reactive binding to element attributes.
- **Media Queries (`@media`)** — `prefers-color-scheme`, `prefers-reduced-motion`, `prefers-contrast`, `orientation`, `width`/`height` ranges, `os`, `target` (`android`, `tablet`, `foldable`, `wear-os`, `android-tv`, `android-xr`), `input`, `spatial`, `h-size`, `v-size`, and `dir`.
- **Feature Queries (`@supports`)** — O(1) capability queries against `FyreElementRegistry` (`@supports (element(ElevatedCard))`, `@supports (shadow())`, plus memoized modifier signature probes).
- **`reset;`** — Clears previously accumulated modifiers from lower-priority rules/layers so utility overrides (e.g., `.vss-unstyled { reset; padding(10.dp); }`) take full control.
- **Interned Style Diffs** — `LocalVMLMockHost` emits minimal `RenderOp.SetInternedStyles` diffs referencing a deduplicated `RenderCommit.styleTable`, updating only affected nodes.

## Example Stylesheets

### Shared Tokens (`/styles/tokens.vss` — `text/vss`)

```css
@layer tokens {
    :root {
        --brand-primary: #4f46e5;
        --surface-card: #ffffff;
        --card-pad: 16;
        --card-radius: 16;
    }

    @media (prefers-color-scheme: dark) {
        :root {
            --brand-primary: #818cf8;
            --surface-card: #1e293b;
        }
    }

    @media (target: wear-os) {
        :root { --card-pad: 10; }
    }
}
```

### Jetpack Dialect (`/styles/jetpack.vss` — `text/jetpack+vss`)

```css
@import url("/styles/tokens.vss") layer(tokens);
@layer tokens, base, components, utilities;

@layer base {
    .vss-card {
        fillMaxWidth();
        background(var(--surface-card), RoundedCornerShape(var(--card-radius)));
        padding(var(--card-pad));
    }
}

@layer components {
    .vss-card {
        &.highlighted {
            reset;
            fillMaxWidth();
            shadow(elevation = 6.dp, shape = RoundedCornerShape(var(--card-radius)));
            background(var(--surface-card), RoundedCornerShape(var(--card-radius)));
            border(2.dp, var(--brand-primary), RoundedCornerShape(var(--card-radius)));
            padding(attr(data-pad type(<number>), 16));
        }
    }

    @supports (element(ElevatedCard)) and (shadow()) {
        .vss-progressive-card {
            shadow(elevation = 4.dp, shape = RoundedCornerShape(var(--card-radius)));
        }
    }
}

@layer utilities {
    .vss-unstyled {
        reset;
        padding(10.dp);
    }
}
```

## Supported Compose Style Statements

- **Layout & Sizing:** `fillMaxWidth`, `fillMaxHeight`, `fillMaxSize`, `size`, `width`, `height`, `requiredSize`, `sizeIn`, `widthIn`, `heightIn`, `defaultMinSize`, `wrapContentWidth`, `wrapContentHeight`, `wrapContentSize`, `aspectRatio`, `weight`, `align`, `matchParentSize`
- **Spacing & Insets:** `padding`, `absolutePadding`, `offset`, `safeDrawingPadding`, `statusBarsPadding`, `navigationBarsPadding`, `imePadding`, `systemBarsPadding`
- **Visual & Drawing:** `background` (color or `Brush.linearGradient`/`verticalGradient`/`horizontalGradient`/`radialGradient`/`sweepGradient`), `border`, `clip`, `clipToBounds`, `shadow`, `alpha`, `opacity`, `zIndex`, `rotate`, `scale`, `graphicsLayer`, `blur`, `shape`
- **Scrolling & Motion:** `verticalScroll`, `horizontalScroll`, `animateContentSize`
- **Interaction & Semantics:** `clickable`, `focusable`, `testTag`, `contentDescription`, `semantics`
- **Typography & Material 3 Containers (§15.3):** `fontSize`, `fontWeight`, `fontFamily`, `fontStyle`, `color`, `lineHeight`, `letterSpacing`, `textAlign`, `textDecoration`, `maxLines`, `textOverflow`, `softWrap`, `containerColor`, `contentColor`, `tonalElevation`, `shadowElevation`
