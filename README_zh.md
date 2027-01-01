# KanvasSVG

[English](README.md) | 简体中文

KanvasSVG 是面向 Compose 的 Kotlin Multiplatform SVG/SVGZ 渲染库，支持限幅 `ImageBitmap` 光栅化、Compose `Canvas` / `DrawScope` / `SvgPainter` / `AnimatedSvgPainter` 矢量直绘，以及无脚本的声明式动画与指针交互。

库面向不受信任或调用方动态提供的图形：解析、动画求值与渲染阶段均强制执行字节数、DOM 复杂度、递归深度、工作量与像素预算，不执行 `<script>`，也不主动发起任何网络或文件系统 I/O。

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

同时提供可空及 `String` 重载（`renderSvgImage`、`parseSvgDocument`、`ParsedSvgDocument.render`、`draw`、`measureLayoutSize`、`measureElementBounds`、`hitTest`）和 `SvgResult` 扩展（`getOrThrow`、`map`、`onSuccess`、`onFailure`、`getOrElse`）。

### 一次解析，多次渲染或直接绘制到 Canvas

```kotlin
val doc = parseSvgDocumentResult(svgBytes).getOrNull() ?: return

// 1）按需指定视口、时间戳或根级 CSS 变量进行光栅化（复杂 SVG 建议在后台线程调用）
val raster = doc.renderResult(SvgRenderOptions {
    viewport = SvgSize(360, 240)
    darkMode = true
    currentColor = Color.White
    sampleTimeMillis = 500L
    cssVariables = mapOf("--accent" to "#38bdf8")
    targetId = "hero"
})

// 2）静态 Compose Painter（复用显示列表缓存，支持 alpha 与 ColorFilter）
val painter = rememberSvgPainter(doc, SvgRenderOptions { currentColor = Color.White })

// 3）直接绘制到 Compose Canvas
Canvas(modifier = Modifier.size(240.dp)) {
    drawSvg(doc)
}
```

`ParsedSvgDocument` 提供元数据与布局查询（`intrinsicWidth`、`intrinsicHeight`、`viewBox`、`title`、`description`、`viewIds`、`elementIds`、`isAnimated`、`animationDurationMillis`、`animationDurationMillis(options)`、`isInteractive`、`measureLayoutSize`、`measurePreciseLayoutSize`、`measureElementBounds`、`hitTest`）。设置 `softwareFiltering = true` 可强制纯 CPU 滤镜；通过 `displayListCachePolicy`（`Auto` / `Always` / `Disabled`）控制显示列表缓存，并可通过 `doc.clearCache()` 显式释放。

### Coil 3

在使用 Coil Compose 的模块中添加 `implementation(project(":kanvas-svg-coil3"))`。该可选模块依赖 Coil Core 3.7.0。在共享的 ImageLoader 上注册一次解码器即可。如果同时使用 `coil-svg`，请优先注册 KanvasSVG。

```kotlin
import androidx.compose.ui.graphics.Color
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import io.github.yukonga.kanvassvg.coil3.KanvasSvgDecoder
import io.github.yukonga.kanvassvg.coil3.kanvasSvg

val loader = ImageLoader.Builder(context)
    .components { add(KanvasSvgDecoder.Factory()) }
    .build()

val request = ImageRequest.Builder(context)
    .data(svgBytes)
    .kanvasSvg(currentColor = Color.White, darkMode = true)
    .build()

AsyncImage(model = request, imageLoader = loader, contentDescription = null)
```

- 工厂接受 `parseOptions` 和 `renderOptions`。默认按 Coil 请求的尺寸、缩放方式和位图限制光栅化，同时遵守 KanvasSVG 的上限（默认布局尺寸的 2 倍，单边最多 2048 像素）。
- 使用 `KanvasSvgDecoder.Factory(renderToBitmap = false)` 开启矢量直绘，每个目标独立持有矢量图像。矢量图像不进入 Coil 内存缓存，绘制仍在绘制线程执行。未启用动画时，两种模式均显示 `sampleTimeMillis` 对应的静态帧。
- 自定义内存缓存键时，在设置键之后调用 `kanvasSvg`。请求覆盖的 `currentColor`、`darkMode` 和 `cssVariables` 都会计入缓存键。CSS 变量会与工厂默认值合并。
- 按请求切换解码器时，使用 `kanvasSvg(factory = decoder)`，让 Coil 在查询内存缓存前区分不同输出。配置相同的工厂可以共享缓存。包含资源回调或交互状态时，缓存按工厂实例隔离。
- 解码器接受 `image/svg+xml`，也会在前 1 KiB 内探测 SVG 标签，并尝试将 gzip 数据解析为 SVGZ。加载网络地址需另行配置 Coil 网络组件。

在示例应用中选择 **Preview → Loader → Coil 3**。静态样例可切换 **Vector** 和 **Bitmap**，动画样例使用矢量播放，交互样例使用 GPU Direct。

#### 在 AsyncImage 中播放 SVG 动画

添加 `implementation(project(":kanvas-svg-coil3-compose"))` 即可引入解码器及其 Coil Compose 集成。按上例创建共享的 `vectorLoader`，注册 `KanvasSvgDecoder.Factory(renderToBitmap = false)`。在可组合函数中，为每个目标分别创建播放实例。直接在图片调用处读取 `playback.transform`，这样开启淡入淡出时，移除图片也会停止播放。

```kotlin
import io.github.yukonga.kanvassvg.coil3.rememberKanvasSvgAnimation

val playback = rememberKanvasSvgAnimation()
AsyncImage(
    model = svgBytes,
    imageLoader = vectorLoader,
    transform = playback.transform,
    contentDescription = null,
)
```

SMIL 和 CSS 动画从 `sampleTimeMillis` 开始，按文档定义的时间播放。设置 `loop = true` 可循环播放有限时间轴，设置 `autoPlay = false` 可从暂停状态开始。加载后通过 `playback.controller` 播放、暂停、跳转或调速。Coil 更换画笔或目标离开组合时，控制器会解绑。目标不可见但仍保留在组合中时，传入 `active = false` 可暂停帧时钟。修改 `loop` 会更新当前控制器。外部样式表可在下次绘制时启动动画，空闲画笔不会轮询加载器。位图结果保持静态。

### 声明式动画与指针交互

```kotlin
val doc = remember(svgBytes) { parseSvgDocument(svgBytes) } ?: return
val controller = rememberSvgAnimationController(doc, autoPlay = true, loop = true)
val painter = rememberAnimatedSvgPainter(controller)

Image(
    painter = painter,
    contentDescription = doc.title,
    contentScale = ContentScale.Fit,
    modifier = Modifier
        .size(360.dp, 220.dp)
        .svgPointerInteraction(controller, contentScale = ContentScale.Fit),
)
```

通过 `play()`、`pause()`、`seekTo(millis)` 和 `speed` 控制播放。`rememberSvgAnimationController` 仅在 `needsFrames` 为 `true` 时请求下一帧。

手动创建的 `AnimatedSvgPainter` 用完后请调用 `close()`；`rememberAnimatedSvgPainter` 会自动处理。

### 外部资源注入

在 `SvgInput.Default` 模式下，调用方通过 `SvgRenderOptions` 显式提供外部资源：

- `imageResolver` — 光栅图、嵌套 SVG、ICC 配置与 `@font-face` Web 字体。
- `fontResolver` — 按字体族名、字重（`1..1000`）与斜体标志提供 OpenType/TrueType 字体字节。
- `styleSheetLoader` — 加载 `<?xml-stylesheet?>`、`<link>` 与 `@import` 引用的外部 CSS。
- `additionalCss` — 追加至根文档作者层级的额外 CSS。
- `cssVariables` — 注入至根级的 `--*` CSS 自定义属性。

遵循 SVG 2 安全静态模式，`<image>` 嵌入的 SVG 不会继承父文档的外部资源解析器。

## 输入模式与默认限额

- `SvgInput.Default`（默认）— 完整无脚本 SVG/SVGZ 渲染、CSS、SMIL 与 CSS 声明式动画、Motion Path 1、`:hover`/`:active` 过渡、滤镜、字体及静态 `<foreignObject>` XHTML 子集（完整矩阵见 [docs/SVG_SUPPORT_zh.md](docs/SVG_SUPPORT_zh.md)）；忽略 `<script>` 与 `on*` 属性。
- `SvgInput.Readme` — 面向 README/注册表等不可信资产的受限沙箱模式：允许受严格属性白名单、纯本地 `#id` 引用与工作量预算约束的声明式 SMIL 动画（仅时钟/同步基准定时，禁止事件触发及修改 `href`/`style`/`on*`/非本地 `url()`）。拒绝 SVGZ、`<!DOCTYPE>`、处理指令、`on*` 属性、`style`/`<style>`、`<image>`、`<foreignObject>` 与非法根 `viewBox`；忽略外部回调、`additionalCss`、`defaultFontFamily`、`cssVariables` 与 `interactionState`。

| 配置项 | 默认值 | 作用范围 |
| --- | --- | --- |
| `SvgParseOptions.maxBytes` | `2 MiB` | 原始输入、SVGZ/XML 解压、实体展开与外部资源总字节上限 |
| `SvgParseOptions.maxElements` / `maxDepth` | `2048` / `24` | 解析后的 DOM 元素总数与 XML 嵌套深度上限 |
| `SvgRenderOptions.maxLayoutSide` / `maxRasterSide` | `4096` / `2048` | 最大 CSS 布局边长与输出位图最长边像素上限 |
| `SvgRenderOptions.maxRasterScale` / `renderDpi` | `2f` / `96f` | 最大光栅缩放倍率与物理单位 DPI |

## 文档与测试

- 能力支持矩阵与后端说明：[docs/SVG_SUPPORT_zh.md](docs/SVG_SUPPORT_zh.md)
- 模块说明：`:kanvas-svg`（核心库）、`:example` / `:example:android`（示例应用）、`tools/`（参考套件审计）

```sh
./gradlew :kanvas-svg:desktopTest
./gradlew :kanvas-svg:svgReferenceAudit -PsvgReferenceRoot=<套件根目录> -PsvgReferencePlan=<计划文件.tsv>
```

可通过 `-PsvgReferenceFontFamily=<字体族>` 与参考环境的默认字体保持一致。

## 开源协议

Apache License 2.0，详见 [LICENSE](LICENSE)。
