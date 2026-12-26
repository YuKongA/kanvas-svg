# KanvasSVG

[English](README.md) | 简体中文

KanvasSVG 是一个面向 Compose 的 Kotlin Multiplatform 静态 SVG/SVGZ 渲染库，支持光栅化为 `ImageBitmap` 以及直接绘制到 Compose `Canvas` / `DrawScope`。

库面向不受信任或动态提供的静态图形：解析与渲染阶段均强制执行字节数、DOM 复杂度、递归深度、工作量与像素预算，且不主动发起任何网络或本地文件系统 I/O。

## 支持目标

| 目标平台 | 源集 | 图形 / 文本后端 |
| --- | --- | --- |
| Android（`minSdk 29`） | `androidMain` | Android Canvas、`TextShaper`（API 31+）、`RenderEffect` / AGSL（API 31+/33+） |
| Desktop JVM（JDK 21） | `desktopMain` | Skiko（Skia / HarfBuzz / ICU / SkSL） |
| iOS & macOS | `appleMain` | Skiko（共享 `skikoMain`） |
| Web（`js`、`wasmJs`） | `webMain` | Skiko（浏览器，需在 Compose 图形运行时就绪后调用） |

## 快速开始

### 单次光栅化

```kotlin
import io.github.yukonga.kanvassvg.*

when (val result = renderSvgImageResult(svgBytes)) {
    is SvgResult.Success -> {
        val raster = result.value // bitmap、width、height、linkRegions、hitTest(x, y)
    }
    is SvgResult.Failure -> {
        // result.reason: SvgFailureReason, result.message: String?
    }
}
```

也提供可空便捷重载：`renderSvgImage`、`parseSvgDocument`、`ParsedSvgDocument.render`。

### 一次解析，多次渲染或 GPU 矢量直绘

```kotlin
val doc = parseSvgDocumentResult(svgBytes).getOrNull() ?: return
// 几何与元数据：doc.intrinsicWidth、doc.intrinsicHeight、doc.viewBox、doc.title、doc.viewIds

// 1）光栅化为 ImageBitmap（每次调用拥有独立缓存与预算；复杂 SVG 建议在后台线程调用）
val dark = doc.renderResult(SvgRenderOptions {
    viewport = SvgSize(360, 240)
    darkMode = true
    targetId = "hero"
})

// 2）直接绘制到 Compose GPU Canvas（不分配整图位图，符合条件的滤镜直接在 GPU 上执行）
Canvas(modifier = Modifier.size(240.dp)) {
    drawSvg(doc)
}
```

如需确定性的纯 CPU 软算滤镜，可设置 `SvgRenderOptions { softwareFiltering = true }`。

### 外部资源注入

在 `SvgInput.Static` 模式下，调用方通过 `SvgRenderOptions` 注入受控外部资源：

- `imageResolver` — 光栅图（`png`/`jpeg`/`gif`/`webp`/`avif`）、外部 SVG、ICC 色彩配置与 `@font-face` Web 字体。
- `fontResolver` — 按字体族名、字重（`1..1000`）与斜体标志提供 OpenType/TrueType 字体字节。
- `styleSheetLoader` — 加载 `<?xml-stylesheet?>`、`<link>` 或 `@import` 引用的外部 CSS。
- `additionalCss` — 追加至根文档作者层级的额外 CSS。

遵循 SVG 2 安全静态模式，`<image>` 嵌入的 SVG 不会继承父文档的外部资源解析器。

## 输入模式与默认限额

- `SvgInput.Static`（默认）— 完整静态 SVG/SVGZ 支持（样式表、CSS 选择器/变量、嵌入图像、滤镜、字体、静态 `<foreignObject>` XHTML 子集）；静默忽略 `on*` 事件属性。
- `SvgInput.Readme` — 面向 README/注册表资产的受限子集；拒绝 SVGZ、`<!DOCTYPE>`、处理指令、`on*` 属性、`style`/`<style>`、`<image>` 与 `<foreignObject>`，并忽略外部回调与 `additionalCss`。

| 配置项 | 默认值 | 作用范围 |
| --- | --- | --- |
| `SvgParseOptions.maxBytes` | `2 MiB` | 原始输入、SVGZ/XML 解压、实体展开与外部资源总字节上限 |
| `SvgParseOptions.maxElements` / `maxDepth` | `2048` / `24` | 解析后的 DOM 元素总数与 XML 嵌套深度上限 |
| `SvgRenderOptions.maxLayoutSide` / `maxRasterSide` | `4096` / `2048` | 最大 CSS 布局边长与输出位图最长边像素上限 |
| `SvgRenderOptions.maxRasterScale` / `renderDpi` | `2f` / `96f` | 最大光栅缩放倍率与物理单位 DPI |

## 文档与测试

- 完整 W3C SVG 2 / CSS 能力支持矩阵与后端说明：[docs/SVG_SUPPORT_zh.md](docs/SVG_SUPPORT_zh.md)
- 模块说明：`:kanvas-svg`（核心库）、`:example` / `:example:android`（跨平台示例）、`tools/`（参考套件审计脚本）

```sh
./gradlew :kanvas-svg:desktopTest
./gradlew :kanvas-svg:svgReferenceAudit -PsvgReferenceRoot=<套件根目录> -PsvgReferencePlan=<计划文件.tsv>
```

## 开源协议

Apache License 2.0，详见 [LICENSE](LICENSE)。
