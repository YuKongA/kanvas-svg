# SVG 与 CSS 能力支持矩阵

[English](SVG_SUPPORT.md) | 简体中文

以 [W3C SVG 2 候选推荐规范](https://www.w3.org/TR/SVG2/) 及其引用的 CSS、SMIL 3 / SVG Animations、Motion Path 1、Filter Effects 1、Masking 1、Compositing 1 与 XML 规范为基准；兼容的 SVG 1.1、SVG Tiny 1.2 与草案扩展均在备注中标明。

- **支持** — 在无脚本渲染与声明式动画边界内按规范实现。
- **部分支持** — 覆盖常见场景，具体限制见备注。

## 1. 文档结构、XML 与模式

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| SVG / SVGZ 与 XML | 支持 | UTF-8/UTF-16、SVGZ（仅 `Default`）、无命名空间根 `<svg>`、`xml:base`、有界内部 `<!ENTITY>` 与 `ID` `<!ATTLIST>`（拒绝外部实体）。`<script>` 与 `on*` 属性在 `Default` 忽略，`on*` 在 `Readme` 拒绝。 |
| 结构元素 | 支持 | `<svg>`、`<g>`、`<defs>`、`<symbol>`、`<use>`（阴影树继承、未知 SVG 容器内 ID 及 `<use>` 事件重定向）、`<a>`（`linkRegions`/`hitTest`）、`<title>`/`<desc>`、`<metadata>`。 |
| 条件处理 | 支持 | `<switch>`、`requiredFeatures`（SVG 1.1 静态集含 `SVG-static`/`Animation`/`SVG-animation`，Tiny 1.2 静态集含 `Animation`）、`requiredExtensions`（XHTML）、`requiredFormats`、`requiredFonts`、`systemLanguage`。 |
| 视图与覆盖 | 支持 | `<view>`、`#id`、`#svgView(...)`、`xpointer(id(...))`，以及 `SvgRenderOptions` 覆盖项（`viewBox`、`preserveAspectRatio`、`targetId`、`renderDpi`、`sampleTimeMillis`、`cssVariables`、`interactionState`）。 |
| `SvgInput.Readme` | 支持 | 受限沙箱子集：允许受严格属性白名单、纯本地 `#id` 引用与工作量预算约束的声明式 SMIL 动画（仅时钟/同步基准定时，禁止事件触发及修改 `href`/`style`/`on*`/非本地 `url()`）。拒绝 SVGZ、`<!DOCTYPE>`、处理指令、`on*`、`style`/`<style>`、`<image>`、`<foreignObject>` 与非法根 `viewBox`；忽略外部回调、`additionalCss`、`defaultFontFamily`、`cssVariables` 与 `interactionState`。 |

## 2. CSS 级联、选择器、值与色彩

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 级联与变量 | 支持 | CSS Cascade 4–5（UA/表现属性/作者/内联/SMIL/CSS 动画/`!important`/过渡优先级、`@layer`、含 `revert-layer` 的宽关键字）、`--*`/`var()`（支持根级 `cssVariables` 注入、循环检测与工作量预算）。 |
| 选择器与嵌套 | 支持 | Selectors 4（`:is`/`:where`/`:not`/`:has`、含 `of S` 的 `:nth-*`、`:lang`、`:link`/`:any-link`、`:target`、`:scope`、`:dir`、`:hover`、`:active`、`::first-letter`）及有界 CSS Nesting 1。 |
| At 规则与媒体查询 | 支持 | `@media`（MQ 4–5 范围语法、`prefers-color-scheme`、静态特性）、`@supports`、`@import`、`@namespace`、`@layer`、`@keyframes`/`@-webkit-keyframes`、`@font-face`（`tech(...)`）、`@color-profile`。 |
| 值与数学函数 | 支持 | CSS Values 4 数学函数（`calc`/`min`/`max`/`clamp`、`abs`/`sign`/`round`/`mod`/`rem`、`pow`/`sqrt`/`hypot`/`log`/`exp`、三角与反三角、常数）及绝对、视口与字体相对单位。 |
| 色彩与 ICC | 支持 | CSS Color 4–5（十六进制、命名色、`currentColor`、`rgb`/`hsl`/`hwb`/`lab`/`lch`/`oklab`/`oklch`、`color()` 空间、`color-mix()`、`light-dark()`、系统色）、ICC v2/v4、CMYK JPEG、覆盖时剥离内嵌配置。 |

## 3. 几何、变换与绘制

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 形状、路径与视口 | 支持 | 全部基础形状、`<path>`（椭圆弧及 SVG Paths 草案 `B/b` bearing）、`viewBox`、`preserveAspectRatio`（含 `defer`）、Tiny 1.2 `viewport-fill`/`viewport-fill-opacity`。 |
| 根元素 CSS 背景 | 部分支持 | 使用 `background-color` 或 `background` 指定画布底色（[CSS Backgrounds 3 §2.11.1](https://www.w3.org/TR/css-backgrounds-3/#root-background)），先于 Tiny 1.2 的 `viewport-fill` 绘制。暂不支持背景图片和嵌套 `<svg>` 元素的背景。 |
| 变换与路径运动 | 支持 | CSS Transforms 1–2（2D、3D 投影、独立 `translate`/`rotate`/`scale`、`transform-origin`、`transform-box`、`calc()`/`%`）与 CSS Motion Path 1（`offset` 简写、`offset-path` 支持 `path()`/基本形状/`ray()`/`url(#id)`、`offset-distance`、`offset-rotate`、`offset-anchor`、`offset-position`）。 |
| 绘制服务器、描边与标记 | 支持 | `<linearGradient>`、`<radialGradient>`（`fr`、切线外填充、`linearRGB`）、`<pattern>`（有界瓦片缓存）、Tiny 1.2 `<solidColor>`、`paint-order`、`context-fill`/`context-stroke`、`pathLength`、`non-scaling-stroke`、`miter-clip`/`arcs`、`<marker>`（`auto-start-reverse`）。 |
| 嵌入图像（`<image>`） | 支持 | PNG、JPEG、GIF、WebP、AVIF 与嵌套 SVG（独立静态模式）；`object-fit`/`object-position`、`image-rendering`。 |

## 4. 裁剪、遮罩、滤镜与合成

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 裁剪与遮罩 | 支持 | `<clipPath>`、CSS `clip-path` 基本形状（`inset`/`circle`/`ellipse`/`polygon`/`rect`/`xywh`/`path`/`shape`）、旧版 `clip: rect(...)`、`<mask>`（`alpha`/`luminance`）、多层 `mask-*`、CSS 渐变遮罩、`mask-border`。 |
| 滤镜（Filter Effects 1） | 支持 | 全部 17 个 SVG 滤镜原语（含 `BackgroundImage`/`BackgroundAlpha`/`FillPaint`/`StrokePaint`）与全部 10 个 CSS `filter` 函数；符合条件的滤镜走 GPU/Skia 加速，其余回退 CPU 软算（`softwareFiltering = true` 强制软算）。 |
| SVG 1.1 [`filterRes`](https://www.w3.org/TR/SVG11/filters.html#FilterEffectsRegion) | 支持 | 在光栅尺寸限制内指定滤镜分辨率。值为零时不绘制引用该滤镜的元素。 |
| 合成与混合 | 支持 | 全部 16 种 `mix-blend-mode`、`isolation`、`opacity` 与 `color-interpolation="linearRGB"` 合成。 |

## 5. 文本、字体与 `<foreignObject>`

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| 文本排版与双向文本 | 支持 | `<text>`、`<tspan>`、`<textPath>`（`startOffset`/`side`/`method="stretch"`）、`<tref>`、`<altGlyph>`、逐字定位/`rotate`、`textLength`/`lengthAdjust`、`inline-size` 换行、Tiny 1.2 `<textArea>`/`<tbreak>`、BiDi（`plaintext`/isolate）、竖排 `writing-mode`/`text-orientation` 与基线。 |
| 空白与换行 | 支持 | CSS Text 3–4（`white-space`、`tab-size`、`text-transform`、`word-break`、`overflow-wrap`、`line-break`、CJK 禁则）及 `text-overflow: clip \| ellipsis`。 |
| 字体与装饰 | 支持 | 系统字体、`SvgFontResolver`、`@font-face`（TTF/OTF/TTC/WOFF，WOFF2 依赖平台字体加载器）、SVG `<font>`、可变字体（`font-variation-settings`/`font-optical-sizing`）、`font-synthesis`、OpenType 特性（`font-feature-settings`/`font-variant`）、`font-size-adjust`、`font-stretch`/`font-width`、`text-rendering`（`optimizeSpeed` 关闭抗锯齿），以及按 SVG 2 沿用元素 `fill`/`stroke` 绘制的 `text-decoration-*`/`text-underline-offset`。 |
| `<foreignObject>` XHTML | 部分支持 | 静态块/行内流、浮动、表格、Flexbox、CSS Grid、`position` + `z-index`、`border-radius`、`box-shadow`、`outline`、背景与 `<img>`/`<svg>`；复杂多层叠放上下文有简化。 |

## 6. 声明式动画与交互状态

| 范围 | 状态 | 说明 |
| --- | --- | --- |
| SMIL / SVG 动画 | 支持 | `<animate>`、`<animateTransform>`、`<animateMotion>`（`<mpath>`、`rotate="auto\|auto-reverse\|<angle>"`）、`<animateColor>`、`<set>`。时钟值、多区间 `begin`/`end`、有界 DAG 同步基准（`id.begin`/`id.end`）、指针事件定时（`click`/`mouseover`/`mouseout`/`mousedown`/`mouseup`）、`repeatCount`/`repeatDur`、`min`/`max`、`restart`、`fill="remove\|freeze"`、`calcMode`（`discrete`/`linear`/`paced`/`spline` 及 `keyTimes`/`keySplines`/`keyPoints`）、`additive`/`accumulate`、Sandwich 合成序与同构路径 `d` 形变插值（含压缩弧标志）。 |
| CSS Animations 1 | 支持 | `@keyframes`/`@-webkit-keyframes`（含 `@layer` 优先级与 `var()` 展开）、`animation` 简写及全部 8 个 `animation-*` 长属性、`cubic-bezier(...)` 与 `steps(...)`、`direction`、`fill-mode`、`play-state`、多动画叠加、变换列表与 2D 矩阵分解插值、CSS `filter`、色彩、长度/`calc()`、`offset-distance`、路径 `d` 及 `stroke-dasharray`。 |
| CSS Transitions 1 | 支持 | `transition` 简写及 `transition-property`/`duration`/`timing-function`/`delay`，支持中断折返缩短因子；运行在 `SvgAnimationController` 独立交互时钟上，时间轴暂停时过渡仍可完成。 |
| 命中测试与指针状态 | 部分支持 | `ParsedSvgDocument.hitTest`/`hitTestResult` 考虑 `pointer-events`、视口溢出裁剪、裁剪路径、`non-scaling-stroke`、绘制顺序（`z-index`）及 `<use>` 重定向。遮罩与虚线间隙不排除命中。文本按字符单元命中，保留命中字符所属的元素和链接；`<image>` 和 `<foreignObject>` 按布局边界框命中。支持 `:hover`/`:active` 及 Compose `SvgAnimationController`、`AnimatedSvgPainter`、`Modifier.svgPointerInteraction`。 |

## 7. 超出范围

- 脚本（`<script>`）、JS 事件处理属性（`on*`）与动态 DOM API。
- 键盘焦点/表单伪类（`:focus`/`:visited`）与 `<foreignObject>` 内的可交互 HTML 表单控件。
- 音视频媒体元素（`<audio>`、`<video>`、`<canvas>`）及隐式网络或文件系统 I/O。

## 8. 架构与后端

| 层级 | 目标平台 | 能力与加速 |
| --- | --- | --- |
| 共享核心（`commonMain`） | 全平台 | XML/SVGZ 解析、CSS 引擎、SMIL 与 CSS 动画/过渡引擎、Motion Path 1 采样、`pointer-events` 命中测试、几何与变换、滤镜 IR 与 16 位 CPU 参考实现、遮罩、文本/`<foreignObject>` 排版、`SvgAnimationController`、`SvgPainter`/`AnimatedSvgPainter` 及 Compose `Canvas`/`DrawScope` 矢量直绘。 |
| Skiko（`skikoMain`） | Desktop、Apple、Web | 直绘缓存 `Skia Picture` 显示列表。符合条件的滤镜使用 Skia `ImageFilter` 和 SkSL `RuntimeEffect`，是否在 GPU 执行取决于目标画布。`feImage` 等其余情况使用软件渲染。 |
| Android（`androidMain`，`minSdk 29`） | Android | 硬件画布安全矩阵追踪、`RenderNode` 显示列表缓存、缩放局部 `Region` 路径命中、`TextShaper`（API 31+，API 29–30 回退），以及通过 `RenderEffect`（API 31+）与 AGSL `RuntimeShader`（API 33+，覆盖全部 10 个 CSS 滤镜及除 `feImage` 外的 16 个 SVG 滤镜原语，含 `linearRGB`）加速滤镜，其余回退至 CPU 软算。 |
