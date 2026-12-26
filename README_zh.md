# KanvasSVG

[English](README.md) | 简体中文

KanvasSVG 是一个 Kotlin Multiplatform 静态 SVG 光栅化库，可将 SVG 与 SVGZ 文档渲染为 Compose `ImageBitmap`，并附带 CSS 像素布局尺寸。

库面向不受信任或调用方动态提供的静态图形场景：解析与渲染阶段均强制执行字节数、DOM 复杂度、递归深度、工作量与像素配额限制，且库自身不发起任何网络或本地文件系统 I/O。

## 支持目标与后端

| 目标平台 | 源集 | 图形 / 文本后端 | 说明 |
| --- | --- | --- | --- |
| Android | `androidMain` | Android Canvas、Paint、Typeface（`minSdk 29`） | API 31+ 使用 `TextShaper`，API 29–30 回退至兼容塑形路径 |
| Desktop JVM | `desktopMain` | Skiko（Skia / HarfBuzz / ICU） | JDK 21 工具链 |
| iOS（`iosArm64`、`iosSimulatorArm64`） | `appleMain` | Skiko | 共享 `skikoMain` |
| macOS（`macosArm64`） | `appleMain` | Skiko | 共享 `skikoMain` |
| Web（`js`、`wasmJs`） | `webMain` | Skiko（浏览器） | 需在 Compose 图形运行时就绪后调用 |

## 快速开始

### 单次光栅化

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
        // raster.width, raster.height: CSS 像素布局尺寸
    }
    is SvgResult.Failure -> {
        // result.reason: SvgFailureReason
        // result.message: String?
    }
}
```

若无需细粒度失败原因，也可直接使用可空便捷重载：`renderSvgImage`、`parseSvgDocument` 与 `ParsedSvgDocument.render`。

### 一次解析，多次渲染

若需在布局前读取固有几何信息，或在主题、视口、片段视图变化时重复渲染而无需重新解析 XML，可使用 `parseSvgDocumentResult`：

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

每次 `render` / `renderResult` 调用均持有独立的样式、资源缓存与工作量预算；渲染为同步操作，面对复杂或含滤镜的 SVG 建议在非 UI 线程调用。

### 外部资源注入

KanvasSVG 不直接访问文件或网络。在 `SvgInput.Static` 模式下，调用方可通过 `SvgRenderOptions` 注入受控外部资源：

- `imageResolver: SvgImageResolver?` — 光栅图像（`image/png`、`image/jpeg`、`image/gif`、`image/webp`、`image/avif`）、外部 SVG 定义（`image/svg+xml`）、ICC 色彩配置文件与 `@font-face` Web 字体字节。
- `fontResolver: SvgFontResolver?` — 按字体族名、字重（`1..1000`）与斜体标志返回 OpenType/TrueType 字体字节。
- `styleSheetLoader: SvgStyleSheetLoader?` — 加载 `<?xml-stylesheet?>`、`<link>` 或 `@import` 引用的外部 CSS。
- `additionalCss: String?` — 追加至根文档作者层级的额外 CSS。

遵循 SVG 2 安全静态处理模式，通过 `<image>` 嵌入的 SVG 不会继承父文档的外部资源解析器。

## 输入模式与默认限额

`SvgParseOptions.input` 提供两种解析模式：

- `SvgInput.Static`（默认）— 完整静态 SVG / SVGZ 支持，包含样式表、CSS 选择器与变量、嵌入图像、滤镜、字体及静态 `<foreignObject>` XHTML 子集。
- `SvgInput.Readme` — 面向 README 与注册表资产的受限子集。拒绝 SVGZ、`<!DOCTYPE>`、处理指令、行内 `style` 属性、`<style>`、`<image>` 与 `<foreignObject>`，并忽略外部资源回调与 `additionalCss`。

默认安全配额：

| 配置项 | 默认值 | 作用范围 |
| --- | --- | --- |
| `SvgParseOptions.maxBytes` | `2 MiB` | 原始输入、SVGZ/XML 解压、实体展开与外部资源总字节上限 |
| `SvgParseOptions.maxElements` | `2048` | 解析后的 DOM 元素总数上限 |
| `SvgParseOptions.maxDepth` | `24` | 解析后的 XML 嵌套深度上限 |
| `SvgRenderOptions.maxLayoutSide` | `4096` | 允许的最大 CSS 布局宽或高 |
| `SvgRenderOptions.maxRasterSide` | `2048` | 输出位图最长边像素上限 |
| `SvgRenderOptions.maxRasterScale` | `2f` | 相对 CSS 布局尺寸的最大光栅缩放倍率 |

## SVG 与 CSS 能力支持

完整的 W3C SVG 2 与 CSS 能力支持矩阵、已知边界与非目标见 [docs/SVG_SUPPORT_zh.md](docs/SVG_SUPPORT_zh.md)。

## 仓库结构

- `:kanvas-svg` — Kotlin Multiplatform SVG 解析与光栅化核心库。
- `:example` / `:example:android` — 跨平台示例应用（Desktop JVM、Android 与 Web `js`/`wasmJs`），用于交互预览解析、渲染、深色模式及布局/位图指标。
- `tools/` — 本地 WPT SVG 与 W3C SVG 1.1 参考测试套件审计脚本。

### 运行测试

```sh
./gradlew :kanvas-svg:desktopTest
```

参考测试集对比（需提供本地 WPT 或 W3C SVG 套件目录）：

```sh
./gradlew :kanvas-svg:svgReferenceAudit -PsvgReferenceRoot=<套件根目录> -PsvgReferencePlan=<计划文件.tsv>
```

## 开源协议

Apache License 2.0，详见 [LICENSE](LICENSE)。
