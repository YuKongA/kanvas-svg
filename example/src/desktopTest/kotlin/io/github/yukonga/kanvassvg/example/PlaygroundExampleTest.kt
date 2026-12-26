package io.github.yukonga.kanvassvg.example

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.asComposeImageBitmap
import io.github.yukonga.kanvassvg.SvgFailureReason
import io.github.yukonga.kanvassvg.SvgInput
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
            val raster = assertNotNull(snapshot.raster, "Sample '${sample.id}' produced null raster")
            assertTrue(raster.width > 0 && raster.height > 0, "Sample '${sample.id}' had non-positive layout size")
            assertTrue(
                raster.bitmap.width > 0 && raster.bitmap.height > 0,
                "Sample '${sample.id}' had non-positive bitmap size",
            )
            assertNotNull(snapshot.viewBox, "Sample '${sample.id}' should expose a valid viewBox")
            assertTrue(hasVisiblePixels(raster.bitmap), "Sample '${sample.id}' rendered fully transparent")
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

        val staticResult = evaluatePlaygroundRender(source, PlaygroundRenderConfig(renderMode = RenderMode.Raster, inputMode = SvgInput.Static))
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
