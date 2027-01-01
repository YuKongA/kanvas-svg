# SVG & CSS Support Matrix

English | [简体中文](SVG_SUPPORT_zh.md)

Baseline: [W3C SVG 2 Candidate Recommendation](https://www.w3.org/TR/SVG2/) and referenced CSS, SMIL 3 / SVG Animations, Motion Path 1, Filter Effects 1, Masking 1, Compositing 1, and XML specifications. Legacy SVG 1.1, SVG Tiny 1.2, and draft extensions are noted explicitly.

- **Supported** — conforms to the specification within no-script rendering and declarative animation bounds.
- **Partial** — covers common cases; limits are listed in Notes.

## 1. Document Structure, XML & Modes

| Area | Status | Notes |
| --- | --- | --- |
| SVG / SVGZ & XML | Supported | UTF-8/UTF-16, SVGZ (`Default` only), unnamespaced root `<svg>`, `xml:base`, bounded internal `<!ENTITY>` and `ID` `<!ATTLIST>` (no external entities). `<script>` and `on*` attributes are ignored in `Default`; `on*` is rejected in `Readme`. |
| Structural elements | Supported | `<svg>`, `<g>`, `<defs>`, `<symbol>`, `<use>` (shadow inheritance, IDs inside unknown SVG containers, and `<use>` event retargeting), `<a>` (`linkRegions` / `hitTest`), `<title>` / `<desc>`, `<metadata>`. |
| Conditional processing | Supported | `<switch>`, `requiredFeatures` (SVG 1.1 static + `SVG-static` + `Animation` + `SVG-animation`; Tiny 1.2 static + `Animation`), `requiredExtensions` (XHTML), `requiredFormats`, `requiredFonts`, `systemLanguage`. |
| Views & overrides | Supported | `<view>`, `#id`, `#svgView(...)`, `xpointer(id(...))`, and `SvgRenderOptions` overrides (`viewBox`, `preserveAspectRatio`, `targetId`, `renderDpi`, `sampleTimeMillis`, `cssVariables`, `interactionState`). |
| `SvgInput.Readme` | Supported | Sandboxed subset allowing bounded, local-only declarative SMIL animations under a strict attribute allowlist and work budgets (clock/syncbase timing only; no event triggers or mutating `href`/`style`/`on*`/external `url()`). Rejects SVGZ, `<!DOCTYPE>`, PIs, `on*`, `style`/`<style>`, `<image>`, `<foreignObject>`, and invalid root `viewBox`; ignores external callbacks, `additionalCss`, `defaultFontFamily`, `cssVariables`, and `interactionState`. |

## 2. CSS Cascade, Selectors, Values & Color

| Area | Status | Notes |
| --- | --- | --- |
| Cascade & variables | Supported | CSS Cascade 4–5 (UA/presentation/author/inline/SMIL/CSS animations/`!important`/transitions, `@layer`, wide keywords including `revert-layer`), `--*` / `var()` with root `cssVariables` injection, cycle and budget guards. |
| Selectors & nesting | Supported | Selectors 4 (`:is`, `:where`, `:not`, `:has`, `:nth-*` incl. `of S`, `:lang`, `:link`/`:any-link`, `:target`, `:scope`, `:dir`, `:hover`, `:active`, `::first-letter`) and bounded CSS Nesting 1. |
| At-rules & media | Supported | `@media` (MQ 4–5 range syntax, `prefers-color-scheme`, static features), `@supports`, `@import`, `@namespace`, `@layer`, `@keyframes` / `@-webkit-keyframes`, `@font-face` (`tech(...)`), `@color-profile`. |
| Values & math | Supported | CSS Values 4 math (`calc`, `min`/`max`/`clamp`, `abs`/`sign`/`round`/`mod`/`rem`, `pow`/`sqrt`/`hypot`/`log`/`exp`, trig/inverse trig, constants) plus absolute, viewport, and font-relative units. |
| Color & ICC | Supported | CSS Color 4–5 (hex, named, `currentColor`, `rgb`/`hsl`/`hwb`/`lab`/`lch`/`oklab`/`oklch`, `color()` spaces, `color-mix()`, `light-dark()`, system colors), ICC v2/v4 profiles, CMYK JPEG, embedded profile stripping on override. |

## 3. Geometry, Transforms & Painting

| Area | Status | Notes |
| --- | --- | --- |
| Shapes, paths & viewports | Supported | All basic shapes, `<path>` (elliptical arcs and SVG Paths draft `B/b` bearings), `viewBox`, `preserveAspectRatio` (incl. `defer`), Tiny 1.2 `viewport-fill` / `viewport-fill-opacity`. |
| Root CSS background | Partial | Solid canvas color from `background-color` or `background` ([CSS Backgrounds 3 §2.11.1](https://www.w3.org/TR/css-backgrounds-3/#root-background)). Painted before Tiny 1.2 `viewport-fill`. Excludes background images and nested `<svg>` elements. |
| Transforms & Motion Path | Supported | CSS Transforms 1–2 (2D, 3D projection, individual `translate`/`rotate`/`scale`, `transform-origin`, `transform-box`, `calc()`/`%`) and CSS Motion Path 1 (`offset` shorthand, `offset-path` with `path()`/basic shapes/`ray()`/`url(#id)`, `offset-distance`, `offset-rotate`, `offset-anchor`, `offset-position`). |
| Paint servers, stroke & markers | Supported | `<linearGradient>`, `<radialGradient>` (`fr`, tangent-outside, `linearRGB`), `<pattern>` (bounded tile cache), Tiny 1.2 `<solidColor>`, `paint-order`, `context-fill`/`context-stroke`, `pathLength`, `non-scaling-stroke`, `miter-clip`/`arcs`, `<marker>` (`auto-start-reverse`). |
| Embedded `<image>` | Supported | PNG, JPEG, GIF, WebP, AVIF, nested SVG (isolated static mode); `object-fit`/`object-position`, `image-rendering`. |

## 4. Clipping, Masking, Filters & Compositing

| Area | Status | Notes |
| --- | --- | --- |
| Clipping & masking | Supported | `<clipPath>`, CSS `clip-path` shapes (`inset`/`circle`/`ellipse`/`polygon`/`rect`/`xywh`/`path`/`shape`), legacy `clip: rect(...)`, `<mask>` (`alpha` & `luminance`), layered `mask-*`, CSS gradient masks, `mask-border`. |
| Filter Effects 1 | Supported | All 17 SVG filter primitives (`BackgroundImage`/`BackgroundAlpha`/`FillPaint`/`StrokePaint`) and all 10 CSS `filter` functions. Eligible filters accelerate on GPU/Skia with CPU fallback (`softwareFiltering = true` forces CPU). |
| SVG 1.1 [`filterRes`](https://www.w3.org/TR/SVG11/filters.html#FilterEffectsRegion) | Supported | Sets the filter resolution within raster limits. Zero disables rendering of the filtered element. |
| Compositing & blending | Supported | All 16 `mix-blend-mode` modes, `isolation`, `opacity`, and `color-interpolation="linearRGB"` compositing. |

## 5. Text, Fonts & `<foreignObject>`

| Area | Status | Notes |
| --- | --- | --- |
| Text layout & BiDi | Supported | `<text>`, `<tspan>`, `<textPath>` (`startOffset`, `side`, `method="stretch"`), `<tref>`, `<altGlyph>`, per-glyph positioning/`rotate`, `textLength`/`lengthAdjust`, `inline-size` wrapping, Tiny 1.2 `<textArea>`/`<tbreak>`, BiDi (`plaintext`/isolates), vertical `writing-mode`/`text-orientation`, baselines. |
| White space & wrapping | Supported | CSS Text 3–4 (`white-space`, `tab-size`, `text-transform`, `word-break`, `overflow-wrap`, `line-break`, CJK kinsoku), `text-overflow: clip \| ellipsis`. |
| Fonts & decorations | Supported | System fonts, `SvgFontResolver`, `@font-face` (TTF/OTF/TTC/WOFF; WOFF2 depends on platform loader), SVG `<font>`, variable fonts (`font-variation-settings`/`font-optical-sizing`), `font-synthesis`, OpenType features (`font-feature-settings`, `font-variant`), `font-size-adjust`, `font-stretch`/`font-width`, `text-rendering` (`optimizeSpeed` disables AA), SVG 2 `text-decoration-*`/`text-underline-offset` painted with element `fill`/`stroke`. |
| `<foreignObject>` XHTML | Partial | Static block/inline, floats, tables, Flexbox, CSS Grid, `position` + `z-index`, `border-radius`, `box-shadow`, `outline`, backgrounds, `<img>`/`<svg>`. Simplified multi-level stacking contexts. |

## 6. Declarative Animation & Interaction

| Area | Status | Notes |
| --- | --- | --- |
| SMIL / SVG Animations | Supported | `<animate>`, `<animateTransform>`, `<animateMotion>` (`<mpath>`, `rotate="auto\|auto-reverse\|<angle>"`), `<animateColor>`, `<set>`. Clock values, multi-interval `begin`/`end`, bounded DAG syncbase (`id.begin`/`id.end`), pointer event timing (`click`, `mouseover`, `mouseout`, `mousedown`, `mouseup`), `repeatCount`/`repeatDur`, `min`/`max`, `restart`, `fill="remove\|freeze"`, `calcMode` (`discrete`/`linear`/`paced`/`spline` with `keyTimes`/`keySplines`/`keyPoints`), `additive`/`accumulate`, Sandwich ordering, and isomorphic path `d` morphing (including compressed arc flags). |
| CSS Animations 1 | Supported | `@keyframes` / `@-webkit-keyframes` (with `@layer` precedence and `var()` resolution), `animation` shorthand and all 8 `animation-*` longhands, `cubic-bezier(...)` and `steps(...)`, `direction`, `fill-mode`, `play-state`, multiple animations, transform-list & 2D matrix decomposition, CSS `filter`, colors, lengths/`calc()`, `offset-distance`, path `d`, and `stroke-dasharray`. |
| CSS Transitions 1 | Supported | `transition` shorthand and `transition-property`/`duration`/`timing-function`/`delay`, interrupted transition retargeting with reversing shortening factor, running on `SvgAnimationController`'s interaction clock so transitions finish even while the timeline is paused. |
| Hit-testing & pointer state | Partial | `hitTest` / `hitTestResult` respect `pointer-events`, clipping, paint order, `non-scaling-stroke` and `<use>` retargeting. Text uses character cells; `<image>` and `<foreignObject>` use layout bounds. Masks and dash gaps do not exclude hits. `Modifier.svgPointerInteraction` drives `:hover` and `:active`. |

## 7. Out of Scope

- Scripting (`<script>`), JS event handlers (`on*`), and live DOM APIs.
- Keyboard focus/form pseudo-classes (`:focus`/`:visited`) and interactive HTML form controls inside `<foreignObject>`.
- Media elements (`<audio>`, `<video>`, `<canvas>`) and implicit network or filesystem I/O.

## 8. Architecture & Backends

| Layer | Targets | Capabilities & Acceleration |
| --- | --- | --- |
| Shared core (`commonMain`) | All targets | XML/SVGZ parser, CSS engine, SMIL & CSS animation/transition engines, Motion Path 1 sampler, `pointer-events` hit-tester, geometry/transforms, filter IR & 16-bit CPU reference engine, masking, text/`<foreignObject>` layout, `SvgAnimationController`, `SvgPainter` / `AnimatedSvgPainter`, and direct Compose `Canvas` / `DrawScope` drawing. |
| Skiko (`skikoMain`) | Desktop, Apple, Web | Direct drawing caches `Skia Picture` display lists. Eligible filters use Skia `ImageFilter` and SkSL `RuntimeEffect`; the backing surface determines whether Skia runs on the GPU. Other cases, including `feImage`, use the software renderer. |
| Android (`androidMain`, `minSdk 29`) | Android | Hardware-safe Canvas matrix tracking, `RenderNode` display-list caching, scaled `Region` path hit-testing, `TextShaper` (API 31+, API 29–30 fallback), and GPU filter acceleration via `RenderEffect` (API 31+) and AGSL `RuntimeShader` (API 33+, covering all 10 CSS filter functions and 16 of 17 SVG filter primitives, all except `feImage`, including `linearRGB`), with CPU fallback. |
