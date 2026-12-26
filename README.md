# KanvasSVG

English | [简体中文](README_zh.md)

KanvasSVG is a Kotlin Multiplatform static SVG rasterizer that renders SVG and SVGZ documents into Compose `ImageBitmap` instances paired with CSS-pixel layout dimensions.

It is designed for untrusted or caller-supplied static graphics: parsing and rendering enforce explicit byte, DOM complexity, recursion, work, and pixel budgets, and the library performs no network or filesystem I/O of its own.

## Targets and Backends

| Target | Source set | Graphics / text backend | Notes |
| --- | --- | --- | --- |
| Android | `androidMain` | Android Canvas, Paint, Typeface (`minSdk 29`) | Uses `TextShaper` on API 31+ with legacy shaping fallback on API 29–30 |
| Desktop JVM | `desktopMain` | Skiko (Skia / HarfBuzz / ICU) | JDK 21 toolchain |
| iOS (`iosArm64`, `iosSimulatorArm64`) | `appleMain` | Skiko | Shares `skikoMain` |
| macOS (`macosArm64`) | `appleMain` | Skiko | Shares `skikoMain` |
| Web (`js`, `wasmJs`) | `webMain` | Skiko (browser) | Call after Compose's graphics runtime initializes |

## Quick Start

### One-shot rasterization

```kotlin
import io.github.yukonga.kanvassvg.SvgParseOptions
import io.github.yukonga.kanvassvg.SvgRenderOptions
import io.github.yukonga.kanvassvg.SvgResult
import io.github.yukonga.kanvassvg.renderSvgImageResult

val result = renderSvgImageResult(
    bytes = svgBytes,
    parseOptions = SvgParseOptions {
        maxBytes = 2 * 1024 * 1024
    },
    renderOptions = SvgRenderOptions {
        maxLayoutSide = 1024
        maxRasterSide = 2048
        maxRasterScale = 2f
        darkMode = false
    },
)

when (result) {
    is SvgResult.Success -> {
        val raster = result.value
        // raster.bitmap: ImageBitmap
        // raster.width, raster.height: CSS pixel layout size
    }
    is SvgResult.Failure -> {
        // result.reason: SvgFailureReason
        // result.message: String?
    }
}
```

Nullable convenience overloads (`renderSvgImage`, `parseSvgDocument`, `ParsedSvgDocument.render`) are also available when detailed failure reasons are not needed.

### Parse once, render repeatedly

Use `parseSvgDocumentResult` when you need intrinsic geometry before layout or want to re-render the same SVG across theme, viewport, or fragment changes without reparsing XML:

```kotlin
import io.github.yukonga.kanvassvg.SvgRenderOptions
import io.github.yukonga.kanvassvg.SvgSize
import io.github.yukonga.kanvassvg.parseSvgDocumentResult

val parsed = parseSvgDocumentResult(svgBytes).getOrNull() ?: return
val intrinsicWidth = parsed.intrinsicWidth
val intrinsicHeight = parsed.intrinsicHeight
val viewBox = parsed.viewBox

val light = parsed.renderResult(SvgRenderOptions {
    viewport = SvgSize(360, 240)
    darkMode = false
})
val dark = parsed.renderResult(SvgRenderOptions {
    viewport = SvgSize(360, 240)
    darkMode = true
})
```

Each `render` / `renderResult` call creates an isolated style, cache, and work-budget context; rendering is synchronous and should be invoked off the UI thread for large or filter-heavy inputs.

### External resources

KanvasSVG never opens files or sockets. In `SvgInput.Static` mode, callers can supply approved external assets via `SvgRenderOptions`:

- `imageResolver: SvgImageResolver?` — raster images (`image/png`, `image/jpeg`, `image/gif`, `image/webp`, `image/avif`), external SVG definitions (`image/svg+xml`), ICC color profiles, and `@font-face` web font bytes.
- `fontResolver: SvgFontResolver?` — OpenType/TrueType font bytes keyed by family name, weight (`1..1000`), and italic flag.
- `styleSheetLoader: SvgStyleSheetLoader?` — external CSS referenced by `<?xml-stylesheet?>`, `<link>`, or `@import`.
- `additionalCss: String?` — author-level CSS appended to the root document.

Per SVG 2 secure static processing, SVG documents loaded via `<image>` do not inherit the outer document's external resource resolvers.

## Input Modes and Limits

`SvgParseOptions.input` selects between two processing modes:

- `SvgInput.Static` (default) — full static SVG and SVGZ support, stylesheets, CSS selectors/variables, embedded images, filters, fonts, and the static `<foreignObject>` XHTML subset.
- `SvgInput.Readme` — restricted element and attribute subset for sanitized README and registry assets. Rejects SVGZ, `<!DOCTYPE>`, processing instructions, inline `style` attributes, `<style>`, `<image>`, and `<foreignObject>`, and ignores external resource callbacks and `additionalCss`.

Default safety limits:

| Option | Default | Scope |
| --- | --- | --- |
| `SvgParseOptions.maxBytes` | `2 MiB` | Encoded input, inflated SVGZ/XML, entity expansion, and external resource budget |
| `SvgParseOptions.maxElements` | `2048` | Parsed DOM element count |
| `SvgParseOptions.maxDepth` | `24` | Parsed XML nesting depth |
| `SvgRenderOptions.maxLayoutSide` | `4096` | Maximum CSS layout width or height |
| `SvgRenderOptions.maxRasterSide` | `2048` | Maximum output bitmap longest side in pixels |
| `SvgRenderOptions.maxRasterScale` | `2f` | Maximum raster density multiplier over CSS layout size |

## SVG & CSS Support

See [docs/SVG_SUPPORT.md](docs/SVG_SUPPORT.md) for the full W3C SVG 2 and CSS capability matrix, known boundaries, and non-goals.

## Repository Structure

- `:kanvas-svg` — Kotlin Multiplatform SVG parser and rasterizer library.
- `:example` / `:example:android` — Multiplatform playground application (Desktop JVM, Android, and Web `js`/`wasmJs`) for inspecting parsing, rendering, dark mode, and layout/bitmap metrics.
- `tools/` — Reference audit utilities for comparing against local WPT SVG and W3C SVG 1.1 suites.

### Running Tests

```sh
./gradlew :kanvas-svg:desktopTest
```

Reference suite comparison (requires a local WPT or W3C SVG checkout):

```sh
./gradlew :kanvas-svg:svgReferenceAudit -PsvgReferenceRoot=<suite-root> -PsvgReferencePlan=<plan.tsv>
```

## License

Apache License 2.0. See [LICENSE](LICENSE).
