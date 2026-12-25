# AGENTS.md

## 项目边界

Kanvas SVG 是 Kotlin Multiplatform 静态光栅化库。入口：`parseSvgDocument` / `parseSvgDocumentResult`、`ParsedSvgDocument.render` / `renderResult`、`renderSvgImage` / `renderSvgImageResult`（配置使用 `SvgParseOptions`、`SvgRenderOptions` Builder/DSL）。输出包含 CSS 像素布局尺寸和独立限幅的 Compose `ImageBitmap`。Android 使用独立图形后端；Desktop、Apple、JS、Wasm 共享 Skiko。目标与源集见 [`kanvas-svg/build.gradle.kts`](kanvas-svg/build.gradle.kts)。

- `SvgInput.Static` 接受 SVG/SVGZ，覆盖部分 CSS、文本、图像、引用和效果。`foreignObject` 限于部分 XHTML 布局。浏览器 DOM、脚本、交互和动画超出项目范围。接受无命名空间 SVG 属于项目兼容行为；独立 SVG 文件须遵循[命名空间要求](https://www.w3.org/TR/SVG2/conform.html#ConformingSVGStandAloneFiles)。
- `SvgInput.Readme` 是项目为 README 和 registry 资产定义的受限模式。分别维护两种模式的允许范围与错误处理。
- 外部资源由调用方通过 `SvgImageResolver`、`styleSheetLoader` 等提供。库不主动访问文件或网络；`<image>` 中的 SVG 不继承父文档的外部资源解析器。变更资源策略前查 [SVG 2 §2.2–2.3](https://www.w3.org/TR/SVG2/conform.html#processing-modes)。
- 保留 SVGZ/XML、实体、资源、递归、工作量和像素限制。复用解析树时，保持每次渲染的样式、资源缓存和预算相互独立。

## 规范优先

- **默认依据 [W3C SVG 2 发布版](https://www.w3.org/TR/SVG2/)**（本指南核对 [2026-10-06 候选推荐快照](https://www.w3.org/TR/2026/CR-SVG2-20261006/)）。从[元素](https://www.w3.org/TR/SVG2/eltindex.html)、[属性](https://www.w3.org/TR/SVG2/attindex.html)或 [CSS 属性](https://www.w3.org/TR/SVG2/propidx.html)索引定位条款，再查正文和引用模块。
- **单独记录旧版和草案行为。** 用 [SVG 2 变更附录](https://www.w3.org/TR/SVG2/changes.html)追踪规则迁移和移除。按来源查 [SVG 1.1 Second Edition](https://www.w3.org/TR/SVG11/)、[SVG Tiny 1.2](https://www.w3.org/TR/SVGTiny12/)（如 `textArea`、`viewport-fill`）或 [SVG Paths 编辑草案](https://svgwg.org/specs/paths/)（如 `B/b` bearing）。记录与 SVG 2 的差异及适用范围。
- **按来源使用证据。** 发布版的规范条款定义预期行为；[实现附录](https://www.w3.org/TR/SVG2/implnote.html)提供椭圆弧转换等算法；[SVG WG 编辑草案](https://svgwg.org/svg2-draft/)和工作组议题用于追踪变更。浏览器、AndroidSVG、测试集和参考图用于复现与交叉验证。

## 实现入口

文件名相对于 `kanvas-svg/src/commonMain/kotlin/io/github/yukonga/kanvassvg/`；平台实现位于对应源集。

| 范围 | 规范 | 代码入口 |
| --- | --- | --- |
| XML、命名空间、错误处理 | [SVG 合规](https://www.w3.org/TR/SVG2/conform.html#ErrorProcessing)、[文档结构](https://www.w3.org/TR/SVG2/struct.html)、[XML](https://www.w3.org/TR/xml/)、[Namespaces](https://www.w3.org/TR/xml-names/) | `SvgImageRaster.kt`、`SvgDocument.kt`、`SvgXmlEntities.kt`、`SvgPlatformInput*.kt` |
| 样式、选择器、单位 | [SVG Styling](https://www.w3.org/TR/SVG2/styling.html)、[CSS Syntax](https://www.w3.org/TR/css-syntax-3/)、[Cascade](https://www.w3.org/TR/css-cascade-4/)、[Selectors](https://www.w3.org/TR/selectors-4/)、[Values](https://www.w3.org/TR/css-values-4/) | `SvgStyle.kt`、`SvgStyleSheets.kt`、`SvgCssConditions.kt`、`SvgCssVariables.kt`、`SvgLength.kt` |
| 视口、坐标、几何 | [坐标系](https://www.w3.org/TR/SVG2/coords.html)、[CSS Transforms](https://www.w3.org/TR/css-transforms-1/)、[路径](https://www.w3.org/TR/SVG2/paths.html)、[形状](https://www.w3.org/TR/SVG2/shapes.html) | `SvgDrawing.kt`、`SvgGeometry.kt`、`SvgLength.kt`、`SvgTransformOrigin.kt`、`SvgProjection.kt` |
| 引用、片段、嵌入 | [`<use>`](https://www.w3.org/TR/SVG2/struct.html#UseElement)、[Linking](https://www.w3.org/TR/SVG2/linking.html#processingURL)、[XML Base](https://www.w3.org/TR/xmlbase/)、[Embedded Content](https://www.w3.org/TR/SVG2/embedded.html) | `SvgDocument.kt`、`SvgView.kt`、`SvgDrawing.kt`、`SvgForeignContent.kt` |
| 填充、描边、标记 | [Painting](https://www.w3.org/TR/SVG2/painting.html)、[Paint Servers](https://www.w3.org/TR/SVG2/pservers.html)、[CSS Color](https://www.w3.org/TR/css-color-4/) | `SvgDrawing.kt`、`SvgGeometry.kt`、`SvgStroke*.kt`、`SvgColorSpaces.kt` |
| 裁剪、遮罩、滤镜、合成 | [Rendering Model](https://www.w3.org/TR/SVG2/render.html)、[CSS Masking](https://www.w3.org/TR/css-masking-1/)、[Filter Effects](https://www.w3.org/TR/filter-effects-1/)、[Compositing](https://www.w3.org/TR/compositing-1/) | `SvgDrawing.kt`、`SvgClipShape.kt`、`SvgMask*.kt`、`SvgFilter.kt`、`SvgCssFilter.kt` |
| 文本、字体、书写方向 | [SVG Text](https://www.w3.org/TR/SVG2/text.html)、[CSS Text](https://www.w3.org/TR/css-text-3/)、[Writing Modes](https://www.w3.org/TR/css-writing-modes-3/)、[CSS Fonts](https://www.w3.org/TR/css-fonts-4/) | `SvgTextLayout.kt`、`SvgTextArea.kt`、`SvgDocumentFonts.kt`、平台 `SvgText.kt` |

## 实现与纠错

1. **写出预期。** 缩成只检验一条规则的 SVG，明确输入模式、引用上下文和单位。核对语法、默认值、继承、坐标基准和错误恢复。例：[SVG 2 §8.6](https://www.w3.org/TR/2026/CR-SVG2-20261006/coords.html#ViewBoxAttribute)：`viewBox` 的宽或高为负时忽略该属性；合法的零尺寸 `viewBox` 禁用该元素的渲染。
2. **修复首次偏离的环节。** 区分用户空间、CSS 视口、引用框和输出位图。共享语义放在 `commonMain`；平台原语、塑形和解码放在对应后端。核对同一几何的绘制、裁剪、测量和标记等受影响调用方。
3. **从条款推导断言。** 优先断言尺寸、坐标、颜色或透明度，覆盖相关的省略值、非法值和退化输入。固定测试字体；像素采样选纯色内部和明确空白区。禁止用素材特判、后端偏移、重录基准图或放宽容差掩盖偏差。允许近似时，说明条款、误差界和适用条件。
4. **报告可验证的范围。** 记录规范版本与章节锚点、实现位置、区别新旧行为的测试和已验证后端。按实际验证结果声明覆盖，注明兼容差异和未验证目标。

## 测试与参考审计

- 用仓库 Gradle wrapper 和 JDK 21 工具链运行最小相关测试集。共享语义先跑 `skikoTest` 对应的 Desktop 测试，例如 `./gradlew :kanvas-svg:desktopTest --tests '*SvgImageRasterTest'`。Android 差异跑 `androidDeviceTest` 并记录设备条件；Web 和 Apple 差异在受影响目标上验证。Web 测试用 `svgRasterTest` 准备运行时。
- 用 [WPT SVG](https://github.com/web-platform-tests/wpt/tree/master/svg) 和 [W3C SVG 1.1 测试集](https://www.w3.org/Graphics/SVG/Test/20110816/) 定位差异。核对用例适用的规范版本、执行前提和草稿状态，再判断实现是否偏离条款。
- 用 [`tools/svg_reference_inventory.py`](tools/svg_reference_inventory.py) 的 `--plan` 从单个本地套件生成 TSV。运行 `:kanvas-svg:svgReferenceAudit -PsvgReferenceRoot=<套件根> -PsvgReferencePlan=<TSV>` 作局部比较。浏览器参照需提供 `-PsvgReferenceViewport=<宽>x<高>` 和 `-PsvgReferenceCaptures=<目录>`。报告：`kanvas-svg/build/reports/svg-reference-audit/results.tsv`。
- 审计按比较行计数；[WPT 用例规则](https://web-platform-tests.org/writing-tests/reftests.html)要求 `match` 择一、`mismatch` 全成立。同一渲染器绘制源和参考 SVG 时，两侧可能复现同一缺陷。采集参照时记录套件版本、浏览器、字体、视口和背景，按套件容差解读结果。单独归因 HTML 宿主、脚本、动画、输入拒绝和预算限制。
