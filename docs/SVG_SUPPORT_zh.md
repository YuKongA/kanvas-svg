# SVG 与 CSS 能力支持矩阵

[English](SVG_SUPPORT.md) | 简体中文

KanvasSVG 以 [W3C SVG 2 候选推荐规范](https://www.w3.org/TR/SVG2/) 及其引用的 CSS、Filter Effects、Masking、Compositing 与 XML 模块为基准实现静态光栅化；兼容的 SVG 1.1、SVG Tiny 1.2 与草案扩展均在备注中单独标明。

状态说明：
- **支持** — 在静态渲染边界内按对应规范实现。
- **部分支持** — 覆盖常见静态场景，具体限制列于备注。
- **超出范围** — 作为无 I/O 的静态光栅化库明确不纳入范围。

---

## 1. 文档结构、XML 与输入模式

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| SVG 与 SVGZ 解码 | 支持 | 支持 UTF-8（可选 BOM）与 UTF-16（LE/BE）解码；SVGZ 仅限 `SvgInput.Static` 模式。 |
| XML 命名空间与 `xml:base` | 支持 | 兼容无命名空间的根 `<svg>`；按 `xml:base` 解析相对 URI。 |
| 内部 DTD `<!ENTITY>` 与 `<!ATTLIST>` | 支持 | 仅限 `Static` 模式。有界展开内部实体；支持 `#REQUIRED` / `#IMPLIED` 的 `ID` 声明（XML 1.0 §3.3.1）；拒绝外部实体与默认值注入。 |
| 结构元素 | 支持 | `<svg>`、`<g>`、`<defs>`、`<symbol>`、`<use>`（阴影树继承）、`<a>`、`<title>`、`<desc>`、`<metadata>`。 |
| 条件处理（`<switch>`） | 支持 | `requiredFeatures`（SVG 1.1 / Tiny 1.2）、`requiredExtensions`（XHTML）、`requiredFormats`、`requiredFonts`、`systemLanguage`。 |
| 视图与片段 | 支持 | `<view>`、`#id`、`#svgView(...)`、`xpointer(id(...))`。 |
| `SvgInput.Readme` 模式 | 支持 | 受限元素与属性子集；拒绝 SVGZ、`<!DOCTYPE>`、处理指令、行内 `style`、`<style>`、`<image>` 与 `<foreignObject>`，并忽略外部回调与 `additionalCss`。 |

---

## 2. 样式、CSS 级联、选择器、值与色彩

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 级联与来源（CSS Cascade 4–5） | 支持 | UA、呈现属性、作者规则、行内样式、`!important`、`@layer`、CSS 宽关键字（`initial`、`inherit`、`unset`、`revert`、`revert-layer`）。 |
| 自定义属性（`--*`、`var()`） | 支持 | 变量替换、回退值、循环检测与工作量预算。 |
| 选择器（Selectors 4） | 支持 | 类型、通配、`#id`（含 `xml:id`）、`.class`、属性选择器及大小写标志、组合器、`:is()`/`:where()`/`:not()`/`:has()`/`:nth-child()`/`:nth-last-child()`（支持 `of S`）、`:nth-of-type()`/`:nth-last-of-type()`、`:lang()`、`:any-link`/`:link`、`:scope`、`:dir()`，以及 `:first-letter`/`::first-letter`（CSS Pseudo-Elements 4）。 |
| CSS Nesting 1 | 支持 | `&`、隐式后代、相对组合器、嵌套 `@media`/`@supports`/`@layer`，限制嵌套深度与选择器展开长度。 |
| At 规则 | 支持 | `@media`、`@supports`、`@import`、`@namespace`、`@layer`、`@font-face`（含 `tech(...)`）、`@color-profile`。 |
| 媒体查询（Media Queries 4–5） | 支持 | `width`/`height`/`aspect-ratio`（传统与范围语法）、`prefers-color-scheme`（由 `darkMode` 驱动）、静态特性（`scripting`、`hover`、`any-hover`、`pointer`、`any-pointer`、`update`、`color-gamut`、`dynamic-range`、`prefers-reduced-motion`、`prefers-contrast`、`forced-colors`）。 |
| 值与数学函数（CSS Values 4） | 支持 | `calc()`、`min()`、`max()`、`clamp()`、`abs()`、`sign()`、`round()`、`mod()`、`rem()`、`pow()`、`sqrt()`、`hypot()`、`log()`、`exp()`、`sin()`/`cos()`/`tan()`、`asin()`/`acos()`/`atan()`/`atan2()` 与常数（`pi`、`e`、`infinity`、`-infinity`、`nan`）；绝对单位、视口单位（`vw`/`vh`/`vmin`/`vmax`/`vi`/`vb`）与字体相对单位（`em`/`rem`/`ex`/`rex`/`ch`/`rch`/`cap`/`rcap`/`ic`/`ric`/`lh`/`rlh`）。 |
| 色彩（CSS Color 4–5） | 支持 | 十六进制、命名色、`currentColor`、`rgb()`/`hsl()`/`hwb()`、`lab()`/`lch()`/`oklab()`/`oklch()`、`color()`（`srgb`、`srgb-linear`、`display-p3`、`display-p3-linear`、`a98-rgb`、`prophoto-rgb`、`rec2020`、`xyz`、`xyz-d50`、`xyz-d65`）、全量空间 `color-mix()`、`light-dark()` 与明暗系统色。 |
| 色彩管理与 ICC | 支持 | `@color-profile`、`<color-profile>`、`icc-color(...)`、ICC v2/v4 配置（矩阵/TRC、旧版 LUT、AToB CLUT）、CMYK JPEG 解码及覆盖时对 PNG/JPEG/WebP/AVIF 内嵌配置的剥离。 |

---

## 3. 坐标、几何、变换与绘制

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 基础形状与路径 | 支持 | `<rect>`、`<circle>`、`<ellipse>`、`<line>`、`<polyline>`、`<polygon>`、`<path>`（含椭圆弧与 SVG Paths 草案 `B/b` bearing 指令）。 |
| 视口与宽高比 | 支持 | `viewBox`、`preserveAspectRatio`（含 `defer`）、`viewport-fill` / `viewport-fill-opacity`（SVG Tiny 1.2）。 |
| 变换（CSS Transforms 1–2） | 支持 | 2D 函数、3D 投影（`matrix3d`、`perspective`、`translate3d`/`rotate3d`/`scale3d`）、独立 CSS 属性（`translate`、`rotate`、`scale`）、`transform-origin`、`transform-box`、参数内 `calc()` 与 `%`。 |
| 绘制服务器 | 支持 | `<linearGradient>`、`<radialGradient>`（含焦点圆 `fr`、切线外区域与 `linearRGB` 插值）、`<pattern>`（有界瓦片缓存）、`<solidColor>`（SVG Tiny 1.2）。 |
| 填充、描边与标记 | 支持 | `fill-rule`、`paint-order`、`context-fill`/`context-stroke`、`stroke-dasharray`/`stroke-dashoffset`、`pathLength`、`vector-effect="non-scaling-stroke"`、`miter-clip`/`arcs` 连接方式、`<marker>`（含 `orient="auto-start-reverse"`）。 |
| 嵌入图像（`<image>`） | 支持 | PNG、JPEG、GIF、WebP、AVIF 与嵌套 SVG（独立安全静态模式）；支持 `object-fit` / `object-position`、`image-rendering`。 |

---

## 4. 裁剪、遮罩、滤镜与合成

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 裁剪（CSS Masking 1） | 支持 | `<clipPath>`、CSS `clip-path` 基本形状（`inset()`、`circle()`、`ellipse()`、`polygon()`、`rect()`、`xywh()`、`path()`、`shape()` 与参考框）及历史属性 `clip: rect(top, right, bottom, left)`（按 CSS Masking 1 附录 A 左上角偏移语义）。 |
| 遮罩（CSS Masking 1） | 支持 | `<mask>`（`alpha` 与 Rec.709 / `linearRGB` `luminance`）、多层 `mask-image`/`mask-mode`/`mask-composite`/`mask-origin`/`mask-clip`、CSS 渐变遮罩（线性、径向、锥形及 CSS Color 4 插值空间）、`mask-border`。 |
| 滤镜（Filter Effects 1） | 支持 | 全部 17 个 SVG 滤镜原语（`feBlend`、`feColorMatrix`、`feComponentTransfer`、`feComposite`、`feConvolveMatrix`、`feDiffuseLighting`、`feSpecularLighting`、`feDisplacementMap`、`feDropShadow`、`feFlood`、`feGaussianBlur`、`feImage`、`feMerge`、`feMorphology`、`feOffset`、`feTile`、`feTurbulence`）、`BackgroundImage`/`BackgroundAlpha`/`FillPaint`/`StrokePaint` 以及 CSS `filter` 函数（`blur`、`brightness`、`contrast`、`drop-shadow`、`grayscale`、`hue-rotate`、`invert`、`opacity`、`saturate`、`sepia`）。 |
| 合成与混合（Compositing 1） | 支持 | 全部可分离与不可分离 `mix-blend-mode`、`isolation`、`opacity` 与 `color-interpolation="linearRGB"` 离屏线性合成。 |

---

## 5. 文本、字体与 `<foreignObject>`

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| SVG 2 文本排版 | 支持 | `<text>`、`<tspan>`、`<textPath>`（`startOffset`、`side`、`method="stretch"`，忽略嵌套 `<textPath>`）、`<tref>`、`<altGlyph>`、逐字 `x`/`y`/`dx`/`dy`/`rotate`、`textLength`/`lengthAdjust`、`text-anchor`、`inline-size` + `text-align` 自动换行、SVG Tiny 1.2 `<textArea>` / `<tbreak>`。 |
| 空白处理与换行（CSS Text 3–4） | 支持 | `white-space` 及其长属性（`white-space-collapse`、`text-wrap-mode`）、`tab-size`（默认 `8`，支持 `<number>` 与 `<length>`，按 CSS Text 3 §4.1.2 制表位与 `0.5ch` 规则对齐）、`text-transform`、`word-break`、`overflow-wrap`、`line-break`、CJK / 标点禁则，以及 `text-overflow: clip \| ellipsis`（CSS Overflow 3）。 |
| 书写方向与双向文本 | 支持 | `direction`、`unicode-bidi`（含 `plaintext` 与 isolate）、竖排 `writing-mode`、`text-orientation`、`dominant-baseline`、`alignment-baseline`、`baseline-shift`。 |
| 字体与文本装饰 | 支持 | 系统字体、`SvgFontResolver`、`@font-face`（TTF/OTF/TTC/WOFF/WOFF2，WOFF2 解码取决于平台字体加载器）、SVG `<font>`、可变字体轴（`wght`/`wdth`/`ital`/`slnt` 与 `font-variation-settings`）、OpenType 特性（`font-feature-settings`、`font-variant`、`font-variant-caps`、`font-variant-ligatures`、`font-variant-numeric`）、`font-size-adjust`、`font-stretch`、`text-decoration-line`/`style`/`thickness`、`text-underline-offset`（按 SVG 2 §11.11 使用声明元素的 `fill`/`stroke` 绘制；`text-decoration-color` 仅参与级联而不单独着色）。 |
| `<foreignObject>` XHTML | 部分支持 | 支持静态块/行内流、浮动、表格（含合并边框与标题）、Flexbox（`flex` 简写、`flex-basis`、换行、对齐）、CSS Grid、`position: static/relative/absolute/fixed` 与 `z-index`、`transform`/`translate`/`rotate`/`scale` 包含块、`border-radius`、外/内 `box-shadow`、`outline` + `outline-offset`、背景与 `<img>`/`<svg>`。非完整浏览器引擎（例如 `outline-style` 当前均按实线绘制，复杂多层叠放上下文有简化）。 |

---

## 6. 超出范围

- 脚本（`<script>`）、事件处理与动态 DOM API。
- SMIL（`<animate>`、`<set>`、`<animateTransform>`、`<animateMotion>`）与 CSS 动画 / 过渡。
- 交互伪类（`:hover`、`:active`、`:focus`、`:visited`）与表单控件。
- 音视频媒体元素（`<audio>`、`<video>`、`<canvas>`）。
- 隐式网络或本地文件系统访问（所有外部资源必须由调用方回调提供）。

---

## 7. 架构与后端

- **共享核心（`commonMain`）**：XML/SVGZ 解析、CSS 级联/选择器/值/色彩、几何、变换、滤镜图、遮罩以及文本 / `<foreignObject>` 排版。
- **Skiko 后端（`skikoMain`）**：Desktop JVM、Apple（`iosArm64`、`iosSimulatorArm64`、`macosArm64`）与 Web（`js`、`wasmJs`）共享。
- **Android 后端（`androidMain`，`minSdk 29`）**：原生 Android Canvas、Paint、Typeface 与 `TextShaper`（API 31+，API 29–30 自动使用兼容塑形回退）。
