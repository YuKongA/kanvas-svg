# KanvasSVG

English | [简体中文](README_zh.md)

KanvasSVG is a Kotlin Multiplatform SVG/SVGZ renderer for Compose. It supports bounded `ImageBitmap` rasterization, direct vector drawing onto Compose `Canvas` / `DrawScope` / `SvgPainter` / `AnimatedSvgPainter`, and no-script declarative animation and pointer interaction.

KanvasSVG is designed for untrusted or caller-supplied graphics: parsing, animation evaluation, and rendering enforce explicit byte, DOM complexity, recursion, work, and pixel budgets. It never executes `<script>` and performs no network or filesystem I/O.

## Targets

| Target | Source set | Backend |
| --- | --- | --- |
| Android (`minSdk 29`) | `androidMain` | Android Canvas, `TextShaper` (API 31+), `RenderEffect` / AGSL (API 31+/33+) |
| Desktop JVM (JDK 21) | `desktopMain` | Skiko (Skia / HarfBuzz / ICU / SkSL) |
| iOS & macOS | `appleMain` | Skiko (shared `skikoMain`) |
| Web (`js`, `wasmJs`) | `webMain` | Skiko (browser; call after Compose graphics init) |

## Quick Start

### One-shot rasterization

```kotlin
import io.github.yukonga.kanvassvg.*

when (val result = renderSvgImageResult(svgBytes)) {
    is SvgResult.Success -> {
        val raster = result.value // bitmap, width, height, linkRegions, hitTest(x, y)
    }
    is SvgResult.Failure -> {
        // result.reason: SvgFailureReason, result.message: String?
    }
}
```

Nullable and `String` overloads (`renderSvgImage`, `parseSvgDocument`, `ParsedSvgDocument.render`, `draw`, `measureLayoutSize`, `measureElementBounds`, `hitTest`) and `SvgResult` helpers (`getOrThrow`, `map`, `onSuccess`, `onFailure`, `getOrElse`) are also provided.

### Parse once, render or draw on a Canvas

```kotlin
val doc = parseSvgDocumentResult(svgBytes).getOrNull() ?: return

// 1) Rasterize at any viewport, timestamp, or root CSS variable override
val raster = doc.renderResult(SvgRenderOptions {
    viewport = SvgSize(360, 240)
    darkMode = true
    currentColor = Color.White
    sampleTimeMillis = 500L
    cssVariables = mapOf("--accent" to "#38bdf8")
    targetId = "hero"
})

// 2) Static Compose Painter (caches display lists, supports alpha & ColorFilter)
val painter = rememberSvgPainter(doc, SvgRenderOptions { currentColor = Color.White })

// 3) Draw directly on a Compose Canvas
Canvas(modifier = Modifier.size(240.dp)) {
    drawSvg(doc)
}
```

`ParsedSvgDocument` exposes metadata and layout queries (`intrinsicWidth`, `intrinsicHeight`, `viewBox`, `title`, `description`, `viewIds`, `elementIds`, `isAnimated`, `animationDurationMillis`, `animationDurationMillis(options)`, `isInteractive`, `measureLayoutSize`, `measurePreciseLayoutSize`, `measureElementBounds`, `hitTest`). Use `softwareFiltering = true` for CPU-only filtering, configure `displayListCachePolicy` (`Auto` / `Always` / `Disabled`), and call `doc.clearCache()` to release cached GPU display lists.

### Coil 3

Add `implementation(project(":kanvas-svg-coil3"))` alongside Coil Compose. The optional module uses Coil Core 3.7.0. Register the decoder once on a shared loader. If you also use `coil-svg`, register KanvasSVG first.

```kotlin
import androidx.compose.ui.graphics.Color
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import io.github.yukonga.kanvassvg.coil3.KanvasSvgDecoder
import io.github.yukonga.kanvassvg.coil3.kanvasSvg

val loader = ImageLoader.Builder(context)
    .components { add(KanvasSvgDecoder.Factory()) }
    .build()

val request = ImageRequest.Builder(context)
    .data(svgBytes)
    .kanvasSvg(currentColor = Color.White, darkMode = true)
    .build()

AsyncImage(model = request, imageLoader = loader, contentDescription = null)
```

- The factory accepts `parseOptions` and `renderOptions`. Rasterization uses Coil’s requested size, scale and bitmap limits within the KanvasSVG caps (by default 2× layout size and 2048 px per side).
- Use `KanvasSvgDecoder.Factory(renderToBitmap = false)` for direct vector drawing. Each target gets its own vector image. Vector draws run on the drawing thread and skip Coil’s memory cache. Without the animation transform, both modes show a static frame at `sampleTimeMillis`.
- Call `kanvasSvg` after setting any custom memory cache key. Overrides for `currentColor`, `darkMode` and `cssVariables` participate in the key. CSS variables merge with factory defaults.
- When switching decoders per request, use `kanvasSvg(factory = decoder)` so Coil can distinguish the outputs before checking its memory cache. Equivalent factories share entries. Factories with resource callbacks or interaction state use separate entries per instance.
- The decoder accepts `image/svg+xml`, detects SVG tags in the first KiB, and probes gzip data for SVGZ. Supply a Coil network fetcher separately for URLs.

In the example app, choose **Preview → Loader → Coil 3**. Static samples support both **Vector** and **Bitmap**. Animated samples use vector playback, and interactive samples use GPU Direct.

#### Animated SVGs in AsyncImage

Add `implementation(project(":kanvas-svg-coil3-compose"))` to include the decoder and its Coil Compose integration. Build a shared `vectorLoader` as above with `KanvasSvgDecoder.Factory(renderToBitmap = false)`. Remember one playback instance per target. Read `playback.transform` directly at the image call site so removing the image also stops playback with crossfade enabled.

```kotlin
import io.github.yukonga.kanvassvg.coil3.rememberKanvasSvgAnimation

val playback = rememberKanvasSvgAnimation()
AsyncImage(
    model = svgBytes,
    imageLoader = vectorLoader,
    transform = playback.transform,
    contentDescription = null,
)
```

SMIL and CSS animations start at `sampleTimeMillis` and follow the document’s timing. Set `loop = true` to repeat a finite timeline or `autoPlay = false` to start paused. After loading, use `playback.controller` to play, pause, seek or change speed. The controller detaches when Coil replaces the painter or the target leaves composition. For a hidden target retained in composition, pass `active = false` to suspend its clock. Changing `loop` updates the current controller. An external stylesheet can start playback on a later draw. Idle painters do not poll the loader. Bitmap results stay static.

### Declarative animation & pointer interaction

```kotlin
val doc = remember(svgBytes) { parseSvgDocument(svgBytes) } ?: return
val controller = rememberSvgAnimationController(doc, autoPlay = true, loop = true)
val painter = rememberAnimatedSvgPainter(controller)

Image(
    painter = painter,
    contentDescription = doc.title,
    contentScale = ContentScale.Fit,
    modifier = Modifier
        .size(360.dp, 220.dp)
        .svgPointerInteraction(controller, contentScale = ContentScale.Fit),
)
```

Control playback with `play()`, `pause()`, `seekTo(millis)` and `speed`. The remembered controller requests frames only while `needsFrames` is true.

Call `close()` when you finish using a directly constructed `AnimatedSvgPainter`. `rememberAnimatedSvgPainter` does this automatically.

### External resources

In `SvgInput.Default` mode, callers supply external assets explicitly through `SvgRenderOptions`:

- `imageResolver` — raster images, nested SVGs, ICC profiles, and `@font-face` web fonts.
- `fontResolver` — OpenType/TrueType font bytes by family, weight (`1..1000`), and italic flag.
- `styleSheetLoader` — external CSS for `<?xml-stylesheet?>`, `<link>`, and `@import`.
- `additionalCss` — author-level CSS appended to the root document.
- `cssVariables` — root-level `--*` CSS custom properties.

Per SVG 2 secure static mode, SVGs embedded via `<image>` never inherit the parent document's external resolvers.

## Input Modes & Default Limits

- `SvgInput.Default` (default) — full no-script SVG/SVGZ rendering, CSS, declarative SMIL & CSS animation, Motion Path 1, `:hover`/`:active` transitions, filters, fonts, and a static `<foreignObject>` XHTML subset (see [docs/SVG_SUPPORT.md](docs/SVG_SUPPORT.md)). `<script>` and `on*` attributes are ignored.
- `SvgInput.Readme` — sandboxed subset for untrusted README/registry assets: allows bounded local-only SMIL animations under a strict attribute allowlist and work budgets (clock/syncbase timing only; no event triggers or mutating `href`/`style`/`on*`/external `url()`). Rejects SVGZ, `<!DOCTYPE>`, processing instructions, `on*` attributes, `style`/`<style>`, `<image>`, `<foreignObject>`, and invalid root `viewBox`; ignores external callbacks, `additionalCss`, `defaultFontFamily`, `cssVariables`, and `interactionState`.

| Option | Default | Scope |
| --- | --- | --- |
| `SvgParseOptions.maxBytes` | `2 MiB` | Encoded input, inflated SVGZ/XML, entity expansion, external resources |
| `SvgParseOptions.maxElements` / `maxDepth` | `2048` / `24` | Parsed DOM element count and XML nesting depth |
| `SvgRenderOptions.maxLayoutSide` / `maxRasterSide` | `4096` / `2048` | Max CSS layout side and max bitmap longest side (px) |
| `SvgRenderOptions.maxRasterScale` / `renderDpi` | `2f` / `96f` | Max raster density multiplier and physical unit DPI |

## Documentation & Tests

- Capability matrix & backend details: [docs/SVG_SUPPORT.md](docs/SVG_SUPPORT.md)
- Modules: `:kanvas-svg` (library), `:example` / `:example:android` (playground), `tools/` (reference suite audit)

```sh
./gradlew :kanvas-svg:desktopTest
./gradlew :kanvas-svg:svgReferenceAudit -PsvgReferenceRoot=<suite-root> -PsvgReferencePlan=<plan.tsv>
```

Use `-PsvgReferenceFontFamily=<family>` to match the reference environment’s default font.

## License

Apache License 2.0 — see [LICENSE](LICENSE).
