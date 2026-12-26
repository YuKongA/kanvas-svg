# SVG & CSS Support Matrix

English | [简体中文](SVG_SUPPORT_zh.md)

KanvasSVG targets static rendering against the [W3C SVG 2 Candidate Recommendation](https://www.w3.org/TR/SVG2/) and its referenced CSS, Filter Effects, Masking, Compositing, and XML specifications. Legacy SVG 1.1, SVG Tiny 1.2, and draft extensions are noted explicitly where supported.

Status legend:
- **Supported** — implemented according to the referenced specification within static rendering limits.
- **Partial** — common static cases are implemented; specific limitations are listed in Notes.
- **Out of scope** — intentionally omitted for a static, I/O-free rasterizer.

---

## 1. Document Structure, XML, and Modes

| Area | Status | Notes |
| --- | --- | --- |
| SVG & SVGZ decoding | Supported | UTF-8 (with optional BOM) and UTF-16 (LE/BE) decoding; SVGZ in `SvgInput.Static` only. |
| XML namespaces & `xml:base` | Supported | Accepts unnamespaced root `<svg>` as a compatibility convenience; resolves relative URIs against `xml:base`. |
| Internal DTD `<!ENTITY>` & `<!ATTLIST>` | Supported | `Static` mode only. Expands bounded internal entities; supports `ID` declarations with `#REQUIRED` or `#IMPLIED` (XML 1.0 §3.3.1); rejects external entities and default-value injection. |
| Structural elements | Supported | `<svg>`, `<g>`, `<defs>`, `<symbol>`, `<use>` (shadow tree inheritance), `<a>`, `<title>`, `<desc>`, `<metadata>`. |
| Conditional processing (`<switch>`) | Supported | `requiredFeatures` (SVG 1.1 / Tiny 1.2), `requiredExtensions` (XHTML), `requiredFormats`, `requiredFonts`, `systemLanguage`. |
| Views & fragments | Supported | `<view>`, `#id`, `#svgView(...)`, `xpointer(id(...))`. |
| `SvgInput.Readme` mode | Supported | Restricted element/attribute set; rejects SVGZ, `<!DOCTYPE>`, processing instructions, inline `style`, `<style>`, `<image>`, and `<foreignObject>`, and ignores external callbacks and `additionalCss`. |

---

## 2. Styling, CSS Cascade, Selectors, Values, and Color

| Area | Status | Notes |
| --- | --- | --- |
| Cascade & origins (CSS Cascade 4–5) | Supported | UA, presentation attributes, author rules, inline styles, `!important`, `@layer`, CSS-wide keywords (`initial`, `inherit`, `unset`, `revert`, `revert-layer`). |
| Custom properties (`--*`, `var()`) | Supported | Substitution, fallbacks, cycle detection, and work budgets. |
| Selectors (Selectors 4) | Supported | Type, universal, `#id` (including `xml:id`), `.class`, `[attr]` operators/case flags, combinators, `:is()`, `:where()`, `:not()`, `:has()`, `:nth-child()`/`:nth-last-child()` (with `of S`), `:nth-of-type()`/`:nth-last-of-type()`, `:lang()`, `:any-link`/`:link`, `:scope`, `:dir()`, plus `:first-letter`/`::first-letter` (CSS Pseudo-Elements 4). |
| CSS Nesting 1 | Supported | `&`, implicit descendant, relative combinators, nested `@media`/`@supports`/`@layer`, bounded nesting depth and selector length. |
| At-rules | Supported | `@media`, `@supports`, `@import`, `@namespace`, `@layer`, `@font-face` (including `tech(...)`), `@color-profile`. |
| Media Queries 4–5 | Supported | `width`/`height`/`aspect-ratio` (legacy & range syntax), `prefers-color-scheme` (via `darkMode`), static features (`scripting`, `hover`, `any-hover`, `pointer`, `any-pointer`, `update`, `color-gamut`, `dynamic-range`, `prefers-reduced-motion`, `prefers-contrast`, `forced-colors`). |
| Values & math (CSS Values 4) | Supported | `calc()`, `min()`, `max()`, `clamp()`, `abs()`, `sign()`, `round()`, `mod()`, `rem()`, `pow()`, `sqrt()`, `hypot()`, `log()`, `exp()`, `sin()`/`cos()`/`tan()`, `asin()`/`acos()`/`atan()`/`atan2()`, constants (`pi`, `e`, `infinity`, `-infinity`, `nan`); absolute, viewport (`vw`/`vh`/`vmin`/`vmax`/`vi`/`vb`), and font-relative (`em`/`rem`/`ex`/`rex`/`ch`/`rch`/`cap`/`rcap`/`ic`/`ric`/`lh`/`rlh`) units. |
| Color (CSS Color 4–5) | Supported | Hex, named colors, `currentColor`, `rgb()`/`hsl()`/`hwb()`, `lab()`/`lch()`/`oklab()`/`oklch()`, `color()` (`srgb`, `srgb-linear`, `display-p3`, `display-p3-linear`, `a98-rgb`, `prophoto-rgb`, `rec2020`, `xyz`, `xyz-d50`, `xyz-d65`), full-space `color-mix()`, `light-dark()`, light/dark system colors. |
| Color management & ICC | Supported | `@color-profile`, `<color-profile>`, `icc-color(...)`, ICC v2/v4 profiles (matrix/TRC, legacy LUT, AToB CLUT), CMYK JPEG decoding, PNG/JPEG/WebP/AVIF embedded profile stripping when overridden. |

---

## 3. Coordinates, Geometry, Transforms, and Painting

| Area | Status | Notes |
| --- | --- | --- |
| Basic shapes & paths | Supported | `<rect>`, `<circle>`, `<ellipse>`, `<line>`, `<polyline>`, `<polygon>`, `<path>` (including elliptical arcs and SVG Paths draft `B/b` bearing commands). |
| Viewports & aspect ratio | Supported | `viewBox`, `preserveAspectRatio` (including `defer`), `viewport-fill` / `viewport-fill-opacity` (SVG Tiny 1.2). |
| Transforms (CSS Transforms 1–2) | Supported | 2D functions, 3D projection (`matrix3d`, `perspective`, `translate3d`/`rotate3d`/`scale3d`), individual CSS properties (`translate`, `rotate`, `scale`), `transform-origin`, `transform-box`, `calc()`/`%` arguments. |
| Paint servers | Supported | `<linearGradient>`, `<radialGradient>` (including focal radius `fr`, tangent-outside fill, and `linearRGB` interpolation), `<pattern>` (bounded tile cache), `<solidColor>` (SVG Tiny 1.2). |
| Fill, stroke, and markers | Supported | `fill-rule`, `paint-order`, `context-fill`/`context-stroke`, `stroke-dasharray`/`stroke-dashoffset`, `pathLength`, `vector-effect="non-scaling-stroke"`, `miter-clip`/`arcs` linejoins, `<marker>` (including `orient="auto-start-reverse"`). |
| Embedded images (`<image>`) | Supported | PNG, JPEG, GIF, WebP, AVIF, and nested SVG (isolated secure static mode); `object-fit` / `object-position`, `image-rendering`. |

---

## 4. Clipping, Masking, Filters, and Compositing

| Area | Status | Notes |
| --- | --- | --- |
| Clipping (CSS Masking 1) | Supported | `<clipPath>`, CSS `clip-path` shapes (`inset()`, `circle()`, `ellipse()`, `polygon()`, `rect()`, `xywh()`, `path()`, `shape()`, reference boxes), and legacy `clip: rect(top, right, bottom, left)` (CSS Masking 1 Appendix A top-left offset semantics). |
| Masking (CSS Masking 1) | Supported | `<mask>` (`alpha` and Rec.709 / `linearRGB` `luminance`), multi-layer `mask-image`/`mask-mode`/`mask-composite`/`mask-origin`/`mask-clip`, CSS gradient masks (linear, radial, conic with CSS Color 4 spaces), `mask-border`. |
| Filter Effects 1 | Supported | All 17 SVG filter primitives (`feBlend`, `feColorMatrix`, `feComponentTransfer`, `feComposite`, `feConvolveMatrix`, `feDiffuseLighting`, `feSpecularLighting`, `feDisplacementMap`, `feDropShadow`, `feFlood`, `feGaussianBlur`, `feImage`, `feMerge`, `feMorphology`, `feOffset`, `feTile`, `feTurbulence`), `BackgroundImage`/`BackgroundAlpha`/`FillPaint`/`StrokePaint`, and CSS `filter` functions (`blur`, `brightness`, `contrast`, `drop-shadow`, `grayscale`, `hue-rotate`, `invert`, `opacity`, `saturate`, `sepia`). |
| Compositing & Blending 1 | Supported | All separable and non-separable `mix-blend-mode` modes, `isolation`, `opacity`, `color-interpolation="linearRGB"` tracked layer compositing. |

---

## 5. Text, Fonts, and `<foreignObject>`

| Area | Status | Notes |
| --- | --- | --- |
| SVG 2 text layout | Supported | `<text>`, `<tspan>`, `<textPath>` (`startOffset`, `side`, `method="stretch"`, nested `<textPath>` ignored), `<tref>`, `<altGlyph>`, per-glyph `x`/`y`/`dx`/`dy`/`rotate`, `textLength`/`lengthAdjust`, `text-anchor`, `inline-size` + `text-align` wrapping, SVG Tiny 1.2 `<textArea>` / `<tbreak>`. |
| White space & line breaking (CSS Text 3–4) | Supported | `white-space` and longhands (`white-space-collapse`, `text-wrap-mode`), `tab-size` (default `8`, `<number>` and `<length>`, CSS Text 3 §4.1.2 tab stops and `0.5ch` rule), `text-transform`, `word-break`, `overflow-wrap`, `line-break`, CJK/kinsoku breaking, plus `text-overflow: clip \| ellipsis` (CSS Overflow 3). |
| Writing modes & BiDi | Supported | `direction`, `unicode-bidi` (including `plaintext` and isolates), vertical `writing-mode`, `text-orientation`, `dominant-baseline`, `alignment-baseline`, `baseline-shift`. |
| Fonts & text decoration | Supported | System fonts, `SvgFontResolver`, `@font-face` (TTF/OTF/TTC/WOFF/WOFF2, platform-dependent WOFF2 decoding), SVG `<font>`, variable font axes (`wght`/`wdth`/`ital`/`slnt` + `font-variation-settings`), OpenType features (`font-feature-settings`, `font-variant`, `font-variant-caps`, `font-variant-ligatures`, `font-variant-numeric`), `font-size-adjust`, `font-stretch`, `text-decoration-line`/`style`/`thickness`, `text-underline-offset` (decorations paint with the declaring element's `fill`/`stroke` per SVG 2 §11.11; `text-decoration-color` is cascaded but not separately painted). |
| `<foreignObject>` XHTML | Partial | Supports static block/inline flow, floats, tables (including collapsed borders and captions), Flexbox (`flex` shorthand, `flex-basis`, wrap, alignment), CSS Grid, `position: static/relative/absolute/fixed` + `z-index`, `transform`/`translate`/`rotate`/`scale` containing blocks, `border-radius`, outer/inset `box-shadow`, `outline` + `outline-offset`, backgrounds, and `<img>`/`<svg>`. Not a full browser layout engine (e.g., `outline-style` currently paints solid rings; complex multi-level CSS stacking contexts are simplified). |

---

## 6. Out of Scope

- Scripting (`<script>`), event handlers, and live DOM APIs.
- SMIL (`<animate>`, `<set>`, `<animateTransform>`, `<animateMotion>`) and CSS animations/transitions.
- Interactive pseudo-classes (`:hover`, `:active`, `:focus`, `:visited`) and form controls.
- Audio/video media elements (`<audio>`, `<video>`, `<canvas>`).
- Implicit network or filesystem access (all external resources must be provided through caller callbacks).

---

## 7. Architecture and Backends

- **Shared core (`commonMain`)**: XML/SVGZ parsing, CSS cascade/selectors/values/color, geometry, transforms, filter graph, masking, and text/`<foreignObject>` layout.
- **Skiko backend (`skikoMain`)**: Shared by Desktop JVM, Apple (`iosArm64`, `iosSimulatorArm64`, `macosArm64`), and Web (`js`, `wasmJs`).
- **Android backend (`androidMain`, `minSdk 29`)**: Native Android Canvas, Paint, Typeface, and `TextShaper` (API 31+, with API 29–30 shaping fallback).
