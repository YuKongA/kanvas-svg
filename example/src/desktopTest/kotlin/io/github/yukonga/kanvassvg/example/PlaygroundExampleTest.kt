package io.github.yukonga.kanvassvg.example

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.yukonga.kanvassvg.example.ui.screen.CoilPreview
import io.github.yukonga.kanvassvg.example.ui.screen.OptionsScreen
import io.github.yukonga.kanvassvg.example.ui.theme.AppColorMode
import io.github.yukonga.kanvassvg.example.ui.theme.PageBackdropBox
import io.github.yukonga.kanvassvg.example.ui.theme.PlaygroundTheme
import io.github.yukonga.kanvassvg.SvgAnimationController
import io.github.yukonga.kanvassvg.SvgFailureReason
import io.github.yukonga.kanvassvg.SvgInput
import io.github.yukonga.kanvassvg.SvgRenderOptions
import io.github.yukonga.kanvassvg.SvgResult
import io.github.yukonga.kanvassvg.SvgSize
import org.jetbrains.skia.Bitmap as SkBitmap
import org.jetbrains.skia.Canvas as SkCanvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaygroundExampleTest {

    @Test
    fun defaultsToGpuDirectAndAllCatalogSamplesDrawCleanly() {
        assertEquals(RenderMode.GpuDirect, PlaygroundRenderConfig().renderMode)
        for (sample in SvgSampleCatalog.samples) {
            val snapshot = evaluatePlaygroundRender(
                source = PlaygroundSource.Text(sample.title, sample.svg),
                config = PlaygroundRenderConfig(
                    inputMode = sample.defaultInput,
                    darkMode = sample.defaultDarkMode,
                ),
            )
            assertNull(snapshot.failure, "Sample '${sample.id}' failed: ${snapshot.failure}")
            assertEquals(RenderMode.GpuDirect, snapshot.renderMode)
            assertNull(snapshot.raster, "GPU Direct mode should not allocate an offscreen raster bitmap")
            val doc = assertNotNull(snapshot.document, "Sample '${sample.id}' missing parsed document")
            val options = assertNotNull(snapshot.renderOptions, "Sample '${sample.id}' missing render options")
            val w = assertNotNull(snapshot.layoutWidth).coerceIn(1, 256)
            val h = assertNotNull(snapshot.layoutHeight).coerceIn(1, 256)
            val bitmap = SkBitmap().apply {
                allocPixelsFlags(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB), true)
            }
            val skCanvas = SkCanvas(bitmap)
            try {
                val drawOutcome = doc.drawResult(skCanvas.asComposeCanvas(), Size(w.toFloat(), h.toFloat()), options)
                assertIs<SvgResult.Success<*>>(drawOutcome, "Direct GPU draw failed for '${sample.id}': $drawOutcome")
            } finally {
                skCanvas.close()
            }
            assertTrue(hasVisiblePixels(bitmap.setImmutable().asComposeImageBitmap()), "Sample '${sample.id}' drew transparent")
            bitmap.close()
        }
    }

    @Test
    fun allCatalogSamplesRenderCleanly() {
        for (sample in SvgSampleCatalog.samples) {
            val snapshot = evaluatePlaygroundRender(
                source = PlaygroundSource.Text(sample.title, sample.svg),
                config = PlaygroundRenderConfig(
                    renderMode = RenderMode.Raster,
                    inputMode = sample.defaultInput,
                    darkMode = sample.defaultDarkMode,
                ),
            )
            assertNull(snapshot.failure, "Sample '${sample.id}' failed: ${snapshot.failure}")
            assertNotNull(snapshot.viewBox, "Sample '${sample.id}' should expose a valid viewBox")
            if (snapshot.isDynamicDocument) {
                assertEquals(
                    RenderMode.GpuDirect,
                    snapshot.renderMode,
                    "Dynamic sample '${sample.id}' must lock to GPU Direct even when Raster is requested",
                )
                assertNull(snapshot.raster, "Dynamic sample '${sample.id}' should not allocate an offscreen raster bitmap")
            } else {
                assertEquals(RenderMode.Raster, snapshot.renderMode)
                val raster = assertNotNull(snapshot.raster, "Sample '${sample.id}' produced null raster")
                assertTrue(raster.width > 0 && raster.height > 0, "Sample '${sample.id}' had non-positive layout size")
                assertTrue(
                    raster.bitmap.width > 0 && raster.bitmap.height > 0,
                    "Sample '${sample.id}' had non-positive bitmap size",
                )
                assertTrue(hasVisiblePixels(raster.bitmap), "Sample '${sample.id}' rendered fully transparent")
            }
        }
    }

    @Test
    fun renderSessionReusesParsedDocumentForRenderOnlyOptionChanges() {
        val sample = SvgSampleCatalog.samples.first { it.id == "dark-mode-css" }
        val bytes = sample.svg.encodeToByteArray()
        val session = PlaygroundRenderSession()

        val first = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, darkMode = false))
        assertNull(first.failure)
        assertFalse(first.reusedParsedDocument)

        val second = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, darkMode = true))
        assertNull(second.failure)
        assertTrue(second.reusedParsedDocument)

        val lightPixels = readAllPixels(assertNotNull(first.raster).bitmap)
        val darkPixels = readAllPixels(assertNotNull(second.raster).bitmap)
        assertFalse(
            lightPixels.contentEquals(darkPixels),
            "Toggling darkMode should change rendered pixels for dark-mode-css sample",
        )
    }

    @Test
    fun fragmentsSampleRendersDistinctViews() {
        val sample = SvgSampleCatalog.samples.first { it.id == "fragments" }
        val bytes = sample.svg.encodeToByteArray()
        val session = PlaygroundRenderSession()

        val sun = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, fragment = "icon-sun"))
        val moon = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, fragment = "icon-moon"))
        val star = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, fragment = "icon-star"))

        val sunPixels = readAllPixels(assertNotNull(sun.raster).bitmap)
        val moonPixels = readAllPixels(assertNotNull(moon.raster).bitmap)
        val starPixels = readAllPixels(assertNotNull(star.raster).bitmap)

        assertFalse(sunPixels.contentEquals(moonPixels), "icon-sun and icon-moon should differ")
        assertFalse(moonPixels.contentEquals(starPixels), "icon-moon and icon-star should differ")
        assertTrue(moon.reusedParsedDocument)
        assertTrue(star.reusedParsedDocument)
    }

    @Test
    fun readmeModeRejectsRestrictedSampleWithInvalidInput() {
        val sample = SvgSampleCatalog.samples.first { it.id == "readme-restricted" }
        val source = PlaygroundSource.Text(sample.title, sample.svg)

        val staticResult = evaluatePlaygroundRender(source, PlaygroundRenderConfig(renderMode = RenderMode.Raster, inputMode = SvgInput.Default))
        assertNull(staticResult.failure)
        assertNotNull(staticResult.raster)

        val readmeResult = evaluatePlaygroundRender(source, PlaygroundRenderConfig(renderMode = RenderMode.Raster, inputMode = SvgInput.Readme))
        assertNull(readmeResult.raster)
        val failure = assertNotNull(readmeResult.failure)
        assertEquals(SvgFailureReason.InvalidInput, failure.reason)
    }

    @Test
    fun externalResourcesSampleUsesInjectedStylesheetAndImage() {
        val sample = SvgSampleCatalog.samples.first { it.id == "external-resources" }
        val bytes = sample.svg.encodeToByteArray()
        val session = PlaygroundRenderSession()

        val light = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, darkMode = false))
        val dark = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, darkMode = true))

        assertNull(light.failure)
        assertNull(dark.failure)
        val lightPixels = readAllPixels(assertNotNull(light.raster).bitmap)
        val darkPixels = readAllPixels(assertNotNull(dark.raster).bitmap)
        assertFalse(
            lightPixels.contentEquals(darkPixels),
            "External stylesheet media query should react to darkMode",
        )
    }

    @Test
    fun additionalCssAndScaleAndViewportAffectOutput() {
        val sample = SvgSampleCatalog.samples.first { it.id == "shapes-gradients" }
        val bytes = sample.svg.encodeToByteArray()
        val session = PlaygroundRenderSession()

        val base = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, maxRasterScale = 1f))
        val scaled = session.render(bytes, PlaygroundRenderConfig(renderMode = RenderMode.Raster, maxRasterScale = 3f))
        val styled = session.render(
            bytes,
            PlaygroundRenderConfig(
                renderMode = RenderMode.Raster,
                maxRasterScale = 1f,
                additionalCss = sample.suggestedCssPresets.first().css,
            ),
        )
        val resized = session.render(
            bytes,
            PlaygroundRenderConfig(
                renderMode = RenderMode.Raster,
                maxRasterScale = 1f,
                viewportWidthText = "180",
                viewportHeightText = "120",
            ),
        )

        val baseRaster = assertNotNull(base.raster)
        val scaledRaster = assertNotNull(scaled.raster)
        val styledRaster = assertNotNull(styled.raster)
        val resizedRaster = assertNotNull(resized.raster)

        assertTrue(scaledRaster.bitmap.width > baseRaster.bitmap.width)
        assertFalse(
            readAllPixels(baseRaster.bitmap).contentEquals(readAllPixels(styledRaster.bitmap)),
            "additionalCss should visibly modify rendered output",
        )
        assertNotEquals(baseRaster.width, resizedRaster.width)
        assertEquals(180, resizedRaster.width)
        assertEquals(120, resizedRaster.height)
    }

    @Test
    fun viewportInputValidationAndMalformedXmlReportClearFailures() {
        assertEquals(ViewportParseResult.None, parseViewportInput("", "  "))
        assertEquals(ViewportParseResult.Valid(SvgSize(320, 200)), parseViewportInput("320", "200"))
        assertIs<ViewportParseResult.Invalid>(parseViewportInput("320", ""))
        assertIs<ViewportParseResult.Invalid>(parseViewportInput("-10", "100"))
        assertIs<ViewportParseResult.Invalid>(parseViewportInput("abc", "100"))

        val invalidViewport = evaluatePlaygroundRender(
            source = PlaygroundSource.Text("Default", SvgSampleCatalog.defaultSample.svg),
            config = PlaygroundRenderConfig(viewportWidthText = "0", viewportHeightText = "100"),
        )
        assertEquals(SvgFailureReason.InvalidOptions, assertNotNull(invalidViewport.failure).reason)

        val malformed = evaluatePlaygroundRender(
            source = PlaygroundSource.Text("Broken", "<svg><rect"),
            config = PlaygroundRenderConfig(),
        )
        assertEquals(SvgFailureReason.InvalidInput, assertNotNull(malformed.failure).reason)
    }

    @Test
    fun maxBytesAndMaxRasterSideLimitsAreApplied() {
        val sample = SvgSampleCatalog.defaultSample
        val bytes = sample.svg.encodeToByteArray()
        val session = PlaygroundRenderSession()

        val tooSmall = session.render(bytes, PlaygroundRenderConfig(maxBytes = 16))
        assertNull(tooSmall.raster)
        assertEquals(SvgFailureReason.InputLimitExceeded, assertNotNull(tooSmall.failure).reason)

        val clamped = session.render(
            bytes,
            PlaygroundRenderConfig(
                renderMode = RenderMode.Raster,
                maxBytes = bytes.size + 1024,
                maxRasterSide = 128,
                maxRasterScale = 4f,
            ),
        )
        assertNull(clamped.failure)
        assertFalse(clamped.reusedParsedDocument)
        val raster = assertNotNull(clamped.raster)
        assertTrue(maxOf(raster.bitmap.width, raster.bitmap.height) <= 128)
    }

    @Test
    fun dynamicSamplesAnimateAndRespondToPointerInteraction() {
        // SMIL sample works in both Default and Readme modes and animates over time.
        val smilSample = SvgSampleCatalog.samples.first { it.id == "smil-motion" }
        for (mode in listOf(SvgInput.Default, SvgInput.Readme)) {
            val snap = evaluatePlaygroundRender(
                PlaygroundSource.Text(smilSample.title, smilSample.svg),
                PlaygroundRenderConfig(inputMode = mode),
            )
            assertNull(snap.failure, "smil-motion failed in $mode: ${snap.failure}")
            val doc = assertNotNull(snap.document)
            assertTrue(doc.isAnimated, "smil-motion should be animated in $mode")
            val frame0 = assertNotNull(doc.render(SvgRenderOptions { sampleTimeMillis = 0L; maxRasterScale = 1f }))
            val frame1 = assertNotNull(doc.render(SvgRenderOptions { sampleTimeMillis = 1_000L; maxRasterScale = 1f }))
            assertFalse(
                readAllPixels(frame0.bitmap).contentEquals(readAllPixels(frame1.bitmap)),
                "smil-motion pixels should advance over time in $mode",
            )
        }

        // CSS @keyframes + Motion Path sample animates over time.
        val cssSample = SvgSampleCatalog.samples.first { it.id == "css-keyframes" }
        val cssDoc = assertNotNull(
            evaluatePlaygroundRender(PlaygroundSource.Text(cssSample.title, cssSample.svg), PlaygroundRenderConfig()).document,
        )
        assertTrue(cssDoc.isAnimated)
        val css0 = assertNotNull(cssDoc.render(SvgRenderOptions { sampleTimeMillis = 0L; maxRasterScale = 1f }))
        val css1 = assertNotNull(cssDoc.render(SvgRenderOptions { sampleTimeMillis = 900L; maxRasterScale = 1f }))
        assertFalse(readAllPixels(css0.bitmap).contentEquals(readAllPixels(css1.bitmap)))

        // Interactive sample responds to hover and SMIL click events.
        val interactiveSample = SvgSampleCatalog.samples.first { it.id == "interactive-controls" }
        val interactiveDoc = assertNotNull(
            evaluatePlaygroundRender(PlaygroundSource.Text(interactiveSample.title, interactiveSample.svg), PlaygroundRenderConfig()).document,
        )
        assertTrue(interactiveDoc.isInteractive)
        val controller = SvgAnimationController(interactiveDoc)
        val idle = assertNotNull(interactiveDoc.render(controller.renderOptions(SvgRenderOptions { maxRasterScale = 1f })))
        controller.advance(0L)
        controller.pointerMove(104f, 152f)
        controller.advance(300_000_000L)
        val hovered = assertNotNull(interactiveDoc.render(controller.renderOptions(SvgRenderOptions { maxRasterScale = 1f })))
        assertFalse(readAllPixels(idle.bitmap).contentEquals(readAllPixels(hovered.bitmap)), "Hover transition should change button visuals")

        controller.pointerDown(104f, 152f)
        controller.pointerUp(104f, 152f)
        assertTrue(controller.needsFrames, "Clicking Pulse Cyan should schedule SMIL ripple")
        controller.advance(500_000_000L)
        val clicked = assertNotNull(interactiveDoc.render(controller.renderOptions(SvgRenderOptions { maxRasterScale = 1f })))
        assertFalse(readAllPixels(hovered.bitmap).contentEquals(readAllPixels(clicked.bitmap)), "Click ripple should change pixels")

        // Temporary XML typo while editing a dynamic SVG preserves the GPU Direct lock instead of flashing Raster controls.
        val session = PlaygroundRenderSession()
        val valid = session.render(interactiveSample.svg.encodeToByteArray(), PlaygroundRenderConfig(renderMode = RenderMode.Raster))
        assertTrue(valid.isDynamicDocument)
        assertEquals(RenderMode.GpuDirect, valid.renderMode)
        val broken = session.render("<svg><rect".encodeToByteArray(), PlaygroundRenderConfig(renderMode = RenderMode.Raster))
        assertNotNull(broken.failure)
        assertTrue(broken.isDynamicDocument)
        assertEquals(RenderMode.GpuDirect, broken.renderMode)
    }

    @Test
    fun switchingLoadersKeepsTheSelectedRenderMode() {
        val bytes = """<svg width="40" height="20"><rect width="40" height="20"/></svg>""".encodeToByteArray()
        val session = PlaygroundRenderSession()
        for (mode in RenderMode.entries) {
            val config = PlaygroundRenderConfig(renderMode = mode)
            val coil = session.render(bytes, config.copy(loader = PreviewLoader.Coil3))
            assertEquals(mode, coil.renderMode)
            assertFalse(coil.isDirectDraw)
            assertNull(coil.raster)
            assertEquals(mode == RenderMode.Raster, assertNotNull(coil.coilInput).decoder.renderToBitmap)

            val native = session.render(bytes, config)
            assertTrue(native.reusedParsedDocument)
            assertEquals(mode, native.renderMode)
            assertNull(native.coilInput)
            assertEquals(mode == RenderMode.GpuDirect, native.isDirectDraw)
            assertEquals(mode == RenderMode.Raster, native.raster != null)
        }
    }

    @Test
    fun changingThemeReevaluatesPlaybackForCachedDocuments() {
        val bytes = """<svg width="40" height="20"><style>
            @media (prefers-color-scheme: dark) {
                @keyframes fade { from { opacity: 1 } to { opacity: 0 } }
                rect { animation: fade 1s linear }
            }
        </style><rect width="40" height="20"/></svg>""".encodeToByteArray()
        val session = PlaygroundRenderSession()
        val config = PlaygroundRenderConfig(loader = PreviewLoader.Coil3, renderMode = RenderMode.Raster)
        assertEquals(RenderMode.Raster, session.render(bytes, config).renderMode)
        val dark = session.render(bytes, config.copy(darkMode = true))
        assertTrue(dark.reusedParsedDocument)
        assertEquals(RenderMode.GpuDirect, dark.renderMode)
        assertEquals(1000L, dark.animationDurationMillis)
        assertFalse(session.render(bytes, config).isDynamicDocument)
    }

    @Test
    fun coilKeepsAnimationsVectorAndLeavesPointerEventsToDirectDrawing() {
        val session = PlaygroundRenderSession()
        val config = PlaygroundRenderConfig(loader = PreviewLoader.Coil3, renderMode = RenderMode.Raster)
        fun preview(id: String): PlaygroundRenderSnapshot {
            val sample = SvgSampleCatalog.samples.first { it.id == id }
            return session.render(sample.svg.encodeToByteArray(), config)
        }
        val animated = preview("smil-motion")
        assertEquals(RenderMode.GpuDirect, animated.renderMode)
        assertFalse(assertNotNull(animated.coilInput).decoder.renderToBitmap)
        val interactive = preview("interactive-controls")
        assertEquals(RenderMode.GpuDirect, interactive.renderMode)
        assertNull(interactive.coilInput)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun coilPreviewSwitchesModeAndStylesForTheSameSource() {
        val bytes = """<svg width="40" height="20"><rect width="40" height="20"/></svg>""".encodeToByteArray()
        val session = PlaygroundRenderSession()
        fun preview(mode: RenderMode, color: String): CoilPreviewInput {
            val config = PlaygroundRenderConfig(loader = PreviewLoader.Coil3, renderMode = mode, additionalCss = "rect { fill: $color }")
            val snapshot = session.render(bytes, config)
            assertNull(snapshot.raster)
            return assertNotNull(snapshot.coilInput)
        }
        val state = mutableStateOf(preview(RenderMode.Raster, "red"))
        var result: SvgResult<SvgSize>? = null
        val scene = ImageComposeScene(width = 120, height = 60, density = Density(1f)) {
            CoilPreview(state.value, ContentScale.Fit, Modifier.fillMaxSize()) { result = it }
        }
        try {
            var t = 0L
            fun checkFrame(output: SvgSize, color: Int) {
                repeat(200) {
                    t += 16_000_000L
                    val frame = scene.render(t)
                    val size = result?.getOrThrow()
                    if (size != null && readAllPixels(frame.toComposeImageBitmap())[30 * 120 + 60] == color) {
                        assertEquals(output, size)
                        return
                    }
                    Thread.sleep(10)
                }
                error("Coil preview did not draw")
            }
            checkFrame(SvgSize(80, 40), 0xffff0000.toInt())
            state.value = preview(RenderMode.GpuDirect, "blue")
            checkFrame(SvgSize(120, 60), 0xff0000ff.toInt())
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun optionsScreenAndTabSwitchComposeAndRenderWithoutCrashing() {
        // Test OptionsScreen directly in both wide (two-column) and narrow (single-column) layouts.
        for ((w, h) in listOf(1280 to 820, 420 to 800)) {
            val scene = ImageComposeScene(width = w, height = h, density = Density(1f)) {
                PlaygroundTheme(colorMode = AppColorMode.Light, blurEnabled = true) {
                    PageBackdropBox {
                        OptionsScreen(
                            config = PlaygroundRenderConfig(),
                            effectiveRenderMode = RenderMode.GpuDirect,
                            activeSample = SvgSampleCatalog.samples.first { it.id == "smil-motion" },
                            sourceLabel = "SMIL & Motion Path",
                            colorMode = AppColorMode.Light,
                            blurEnabled = true,
                            bottomInnerPadding = 0.dp,
                            onConfigChange = {},
                            onColorModeChange = {},
                            onBlurEnabledChange = {},
                            onResetSample = {},
                        )
                    }
                }
            }
            try {
                scene.render(0L)
                scene.render(16_000_000L)
            } finally {
                scene.close()
            }
        }

        // Test full Playground app and click the real Options & Source tabs across all layout breakpoints.
        fun findNodeByLabel(node: SemanticsNode, label: String): SemanticsNode? {
            val desc = node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
            val text = node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
            if (label in desc || label in text) return node
            for (child in node.children) {
                findNodeByLabel(child, label)?.let { return it }
            }
            return null
        }
        for ((w, h) in listOf(1280 to 820, 720 to 820, 420 to 800)) {
            val scene = ImageComposeScene(width = w, height = h, density = Density(1f)) {
                KanvasSvgExampleApp()
            }
            try {
                var t = 0L
                fun pump(frames: Int = 10, sleepMs: Long = 0L) {
                    if (sleepMs > 0L) Thread.sleep(sleepMs)
                    repeat(frames) {
                        scene.render(t)
                        t += 16_000_000L
                    }
                }
                pump(5, sleepMs = 150L)
                // Open sample picker, select a dynamic sample, then switch to Options and Source!
                val sampleCard = scene.semanticsOwners.firstNotNullOfOrNull { owner ->
                    findNodeByLabel(owner.unmergedRootSemanticsNode, "Gradients & Paths")
                }
                if (sampleCard != null) {
                    val c = sampleCard.boundsInRoot.center
                    scene.sendPointerEvent(PointerEventType.Press, c)
                    pump(2)
                    scene.sendPointerEvent(PointerEventType.Release, c)
                    pump(10)
                    val smilItem = scene.semanticsOwners.firstNotNullOfOrNull { owner ->
                        findNodeByLabel(owner.unmergedRootSemanticsNode, "SMIL & Motion Path")
                    }
                    if (smilItem != null) {
                        val sc = smilItem.boundsInRoot.center
                        scene.sendPointerEvent(PointerEventType.Press, sc)
                        pump(2)
                        scene.sendPointerEvent(PointerEventType.Release, sc)
                        pump(10, sleepMs = 150L)
                    }
                }
                for (tabLabel in listOf("Options", "Source", "Preview", "Options")) {
                    val target = scene.semanticsOwners.firstNotNullOfOrNull { owner ->
                        findNodeByLabel(owner.unmergedRootSemanticsNode, tabLabel)
                    }
                    assertNotNull(target, "Could not find tab '$tabLabel' at ${w}x$h")
                    val center = target.boundsInRoot.center
                    scene.sendPointerEvent(PointerEventType.Press, center)
                    pump(2)
                    scene.sendPointerEvent(PointerEventType.Release, center)
                    pump(25, sleepMs = 50L)
                }
            } finally {
                scene.close()
            }
        }
    }

    private fun readAllPixels(bitmap: ImageBitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.readPixels(pixels)
        return pixels
    }

    private fun hasVisiblePixels(bitmap: ImageBitmap): Boolean {
        val pixels = readAllPixels(bitmap)
        return pixels.any { (it ushr 24) != 0 }
    }
}
