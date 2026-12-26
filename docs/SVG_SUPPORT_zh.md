# SVG 与 CSS 能力支持矩阵

[English](SVG_SUPPORT.md) | 简体中文

以 [W3C SVG 2 候选推荐规范](https://www.w3.org/TR/SVG2/) 及其引用的 CSS、Filter Effects、Masking、Compositing 与 XML 模块为基准；兼容的 SVG 1.1、SVG Tiny 1.2 与草案扩展均在备注中标明。

- **支持** — 在静态渲染边界内按规范实现。
- **部分支持** — 覆盖常见静态场景，具体限制见备注。

## 1. 文档结构、XML 与模式

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| SVG / SVGZ 与 XML | 支持 | UTF-8/UTF-16、SVGZ（仅 `Static`）、无命名空间根 `<svg>`、`xml:base`、有界内部 `<!ENTITY>` 与 `ID` `<!ATTLIST>`（拒绝外部实体）。`on*` 属性在 `Static` 忽略、在 `Readme` 拒绝。 |
| 结构元素 | 支持 | `<svg>`、`<g>`、`<defs>`、`<symbol>`、`<use>`（阴影树继承）、`<a>`（`linkRegions`/`hitTest`，遵循 `pointer-events` 与 `visibility`）、`<title>`/`<desc>`（暴露于 `ParsedSvgDocument`）、`<metadata>`。 |
| 条件处理 | 支持 | `<switch>`、`requiredFeatures`（SVG 1.1 静态集含 `SVG-static`、Tiny 1.2 静态集）、`requiredExtensions`（XHTML）、`requiredFormats`、`requiredFonts`、`systemLanguage`。 |
| 视图与覆盖 | 支持 | `<view>`、`#id`、`#svgView(...)`、`xpointer(id(...))`，以及 `SvgRenderOptions` 类型化覆盖（`viewBox`、`preserveAspectRatio`、`targetId`、`renderDpi`）。 |
| `SvgInput.Readme` | 支持 | 受限子集，拒绝 SVGZ、`<!DOCTYPE>`、处理指令、`on*`、`style`/`<style>`、`<image>`、`<foreignObject>`，并忽略外部回调。 |

## 2. CSS 级联、选择器、值与色彩

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 级联与变量 | 支持 | CSS Cascade 4–5（来源优先级、`!important`、`@layer`、含 `revert-layer` 的宽关键字）、`--*`/`var()`（循环检测与工作量预算）。 |
| 选择器与嵌套 | 支持 | Selectors 4（`:is`/`:where`/`:not`/`:has`、含 `of S` 的 `:nth-*`、`:lang`、`:link`/`:any-link`、`:target`、`:scope`、`:dir`、`::first-letter`）及有界 CSS Nesting 1。 |
| At 规则与媒体查询 | 支持 | `@media`（MQ 4–5 范围语法、`prefers-color-scheme`、静态特性）、`@supports`、`@import`、`@namespace`、`@layer`、`@font-face`（含 `tech(...)`）、`@color-profile`。 |
| 值与数学函数 | 支持 | CSS Values 4 数学函数（`calc`/`min`/`max`/`clamp`、取整/幂指/三角与反三角、常数）及绝对、视口与字体相对单位。 |
| 色彩与 ICC | 支持 | CSS Color 4–5（十六进制、命名色、`currentColor`、`rgb`/`hsl`/`hwb`/`lab`/`lch`/`oklab`/`oklch`、`color()` 空间、`color-mix()`、`light-dark()`、系统色）、ICC v2/v4、CMYK JPEG、覆盖时剥离内嵌配置。 |

## 3. 几何、变换与绘制

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 形状、路径与视口 | 支持 | 全部基础形状、`<path>`（椭圆弧及 SVG Paths 草案 `B/b` bearing）、`viewBox`、`preserveAspectRatio`（含 `defer`）、Tiny 1.2 `viewport-fill`/`viewport-fill-opacity`。 |
| 变换 | 支持 | CSS Transforms 1–2（2D、3D 投影、独立 `translate`/`rotate`/`scale`、`transform-origin`、`transform-box`、`calc()`/`%`）。 |
| 绘制服务器、描边与标记 | 支持 | `<linearGradient>`、`<radialGradient>`（`fr`、切线外填充、`linearRGB`）、`<pattern>`（有界瓦片缓存）、Tiny 1.2 `<solidColor>`、`paint-order`、`context-fill`/`context-stroke`、`pathLength`、`non-scaling-stroke`、`miter-clip`/`arcs`、`<marker>`（含 `auto-start-reverse`）。 |
| 嵌入图像（`<image>`） | 支持 | PNG、JPEG、GIF、WebP、AVIF 与嵌套 SVG（独立静态模式）；`object-fit`/`object-position`、`image-rendering`。 |

## 4. 裁剪、遮罩、滤镜与合成

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 裁剪与遮罩 | 支持 | `<clipPath>`、CSS `clip-path` 基本形状（`inset`/`circle`/`ellipse`/`polygon`/`rect`/`xywh`/`path`/`shape`）、旧版 `clip: rect(...)`、`<mask>`（`alpha`/`luminance`）、多层 `mask-*`、CSS 渐变遮罩、`mask-border`。 |
| 滤镜（Filter Effects 1） | 支持 | 全部 17 个 SVG 滤镜原语（含 `BackgroundImage`/`BackgroundAlpha`/`FillPaint`/`StrokePaint`）与全部 10 个 CSS `filter` 函数；符合条件的滤镜支持 GPU/Skia 加速，其余自动回退 CPU 软算（`softwareFiltering = true` 强制软算）。 |
| 合成与混合 | 支持 | 全部 16 种 `mix-blend-mode`、`isolation`、`opacity` 与 `color-interpolation="linearRGB"` 线性合成。 |

## 5. 文本、字体与 `<foreignObject>`

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 文本排版与双向文本 | 支持 | `<text>`、`<tspan>`、`<textPath>`（`startOffset`/`side`/`method="stretch"`）、`<tref>`、`<altGlyph>`、逐字定位/`rotate`、`textLength`/`lengthAdjust`、`inline-size` 换行、Tiny 1.2 `<textArea>`/`<tbreak>`、BiDi（`plaintext`/isolate）、竖排 `writing-mode`/`text-orientation` 与基线。 |
| 空白与换行 | 支持 | CSS Text 3–4（`white-space`、`tab-size`、`text-transform`、`word-break`、`overflow-wrap`、`line-break`、CJK 禁则）及 `text-overflow: clip \| ellipsis`。 |
| 字体与装饰 | 支持 | 系统字体、`SvgFontResolver`、`@font-face`（TTF/OTF/TTC/WOFF，WOFF2 依赖平台字体加载器）、SVG `<font>`、可变字体轴与 `font-variation-settings`、OpenType 特性（`font-feature-settings`、`font-variant` `caps`/`ligatures`/`numeric`/`position`/`east-asian`）、`font-size-adjust`、`font-stretch`/`font-width`、`text-rendering`（`optimizeSpeed` 关闭抗锯齿）、`text-decoration-*`/`text-underline-offset`（按 SVG 2 §11.11 沿用元素 `fill`/`stroke` 绘制）。 |
| `<foreignObject>` XHTML | 部分支持 | 静态块/行内流、浮动、表格、Flexbox、CSS Grid、`position` + `z-index`、`border-radius`、`box-shadow`、`outline`（实线）、背景与 `<img>`/`<svg>`；复杂多层叠放上下文有简化。 |

## 6. 超出范围

- 脚本（`<script>`）、事件执行与动态 DOM API。
- SMIL（`<animate*>`/`<set>`）与 CSS 动画/过渡。
- 交互伪类（`:hover`/`:active`/`:focus`/`:visited`）与表单控件。
- 音视频媒体元素（`<audio>`、`<video>`、`<canvas>`）及隐式网络/文件 I/O。

## 7. 架构与后端

- **共享核心（`commonMain`）**：XML/SVGZ 解析、CSS 引擎、几何与变换、滤镜 IR 与 16 位 CPU 软算参考实现、遮罩、文本/`<foreignObject>` 排版，以及 Compose `Canvas`/`DrawScope` 矢量直绘。
- **Skiko（`skikoMain`）**：Desktop、Apple 与 Web 共享；直绘通过 `Skia Picture` 按选项/尺寸有界缓存并复用显示列表；除 `feImage` 外的 16 个 SVG 滤镜原语（含 `linearRGB` 管线与 `feTurbulence`/`feDisplacementMap`/`feConvolveMatrix`/光照等 SkSL 着色器）及全部 CSS 滤镜通过 Skia `ImageFilter` + SkSL `RuntimeEffect` 在 Compose `Canvas` 上执行零回读 GPU 滤镜层、在位图光栅化上走原生 SIMD，其余情况回退至 CPU 软算。
- **Android（`androidMain`，`minSdk 29`）**：硬件画布安全的矩阵栈追踪、硬件画布 `RenderNode` 显示列表缓存、`TextShaper`（API 31+，API 29–30 回退），以及在硬件画布与大尺寸离屏 `HardwareRenderer` 上通过单趟 GPU `RenderEffect`（API 31+）与 API 33+ AGSL `RuntimeShader`（含两级执行器：零离屏单趟及基于 GPU `HardwareBuffer` 的多输入/逐原语子区域 AGSL，覆盖除 `feImage` 外的 16 个滤镜原语与 `linearRGB`）加速滤镜，其余回退至 CPU 软算。
