# KanvasSVG

English | [简体中文](README_zh.md)

KanvasSVG is a Kotlin Multiplatform static SVG/SVGZ renderer for Compose, supporting both `ImageBitmap` rasterization and direct vector drawing onto Compose `Canvas` / `DrawScope`.

Built for untrusted or caller-supplied static graphics, parsing and rendering enforce explicit byte, DOM complexity, recursion, work, and pixel budgets without performing any network or filesystem I/O.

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

Nullable overloads (`renderSvgImage`, `parseSvgDocument`, `ParsedSvgDocument.render`) are also available.

### Parse once, reuse across renders or draw directly on GPU

```kotlin
val doc = parseSvgDocumentResult(svgBytes).getOrNull() ?: return
// Geometry & metadata: doc.intrinsicWidth, doc.intrinsicHeight, doc.viewBox, doc.title, doc.viewIds

// 1) Rasterize to ImageBitmap (isolated caches & budgets per call; call off UI thread for heavy SVGs)
val dark = doc.renderResult(SvgRenderOptions {
    viewport = SvgSize(360, 240)
    darkMode = true
    targetId = "hero"
})

// 2) Or draw vectors & eligible filters directly onto Compose's GPU Canvas (no output bitmap)
Canvas(modifier = Modifier.size(240.dp)) {
    drawSvg(doc)
}
```

Set `SvgRenderOptions { softwareFiltering = true }` to force deterministic CPU software filtering.

### External resources

In `SvgInput.Static` mode, callers inject approved assets via `SvgRenderOptions`:

- `imageResolver` — raster images (`png`/`jpeg`/`gif`/`webp`/`avif`), external SVGs, ICC profiles, and `@font-face` web fonts.
- `fontResolver` — OpenType/TrueType font bytes by family, weight (`1..1000`), and italic flag.
- `styleSheetLoader` — external CSS referenced by `<?xml-stylesheet?>`, `<link>`, or `@import`.
- `additionalCss` — extra author-level CSS appended to the root document.

Per SVG 2 secure static mode, SVGs embedded via `<image>` never inherit the parent document's external resolvers.

## Input Modes & Default Limits

- `SvgInput.Static` (default) — full static SVG/SVGZ support (stylesheets, CSS selectors/variables, embedded images, filters, fonts, static `<foreignObject>` XHTML subset); `on*` event attributes are ignored.
- `SvgInput.Readme` — strict subset for README/registry assets; rejects SVGZ, `<!DOCTYPE>`, processing instructions, `on*` attributes, `style`/`<style>`, `<image>`, and `<foreignObject>`, and ignores external callbacks and `additionalCss`.

| Option | Default | Scope |
| --- | --- | --- |
| `SvgParseOptions.maxBytes` | `2 MiB` | Encoded input, inflated SVGZ/XML, entity expansion, external resources |
| `SvgParseOptions.maxElements` / `maxDepth` | `2048` / `24` | Parsed DOM element count and XML nesting depth |
| `SvgRenderOptions.maxLayoutSide` / `maxRasterSide` | `4096` / `2048` | Max CSS layout side and max bitmap longest side (px) |
| `SvgRenderOptions.maxRasterScale` / `renderDpi` | `2f` / `96f` | Max raster density multiplier and physical unit DPI |

## Documentation & Tests

- Full W3C SVG 2 / CSS capability matrix & backend details: [docs/SVG_SUPPORT.md](docs/SVG_SUPPORT.md)
- Modules: `:kanvas-svg` (core library), `:example` / `:example:android` (playground app), `tools/` (reference suite audit)

```sh
./gradlew :kanvas-svg:desktopTest
./gradlew :kanvas-svg:svgReferenceAudit -PsvgReferenceRoot=<suite-root> -PsvgReferencePlan=<plan.tsv>
```

## License

Apache License 2.0 — see [LICENSE](LICENSE).
