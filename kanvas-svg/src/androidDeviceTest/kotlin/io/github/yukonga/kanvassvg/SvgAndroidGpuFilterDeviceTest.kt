package io.github.yukonga.kanvassvg

import android.graphics.Bitmap as AndroidBitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgAndroidGpuFilterDeviceTest {
    @Test
    fun allAgslShadersCompileAndTwoTierGpuFiltersMatchSoftwareReference() {
        val shaderErrors = verifyAllAgslShadersCompile()
        assertEquals("All 14 AGSL shaders must compile cleanly: $shaderErrors", emptyList<String>(), shaderErrors)

        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="160" height="160">
              <defs>
                <!-- Tier 1: procedural flood + arithmetic in linearRGB -->
                <filter id="procArith" x="0" y="0" width="100%" height="100%">
                  <feFlood flood-color="#4080c0" result="fl"/>
                  <feComposite in="SourceGraphic" in2="fl" operator="arithmetic" k1="0" k2="0.5" k3="0.5" k4="0"/>
                </filter>
                <!-- Tier 2: two non-procedural inputs in arithmetic (linearRGB) -->
                <filter id="twoInputArith" x="0" y="0" width="100%" height="100%">
                  <feOffset in="SourceGraphic" dx="8" dy="8" result="shifted"/>
                  <feComposite in="SourceGraphic" in2="shifted" operator="arithmetic" k1="0.2" k2="0.6" k3="0.4" k4="0"/>
                </filter>
                <!-- Tier 2: non-procedural map feDisplacementMap (offset SourceGraphic as displacement field) -->
                <linearGradient id="dispGrad" x1="0" y1="0" x2="1" y2="0">
                  <stop offset="0" stop-color="#ff4020"/>
                  <stop offset="1" stop-color="#2080ff"/>
                </linearGradient>
                <filter id="nonProcDisp" x="0" y="0" width="100%" height="100%" color-interpolation-filters="sRGB">
                  <feOffset in="SourceGraphic" dx="0" dy="0" result="mapImg"/>
                  <feDisplacementMap in="SourceGraphic" in2="mapImg" scale="16" xChannelSelector="R" yChannelSelector="B"/>
                </filter>
                <!-- Tier 2: per-primitive subregion clipping with feTile -->
                <filter id="subregionTile" filterUnits="userSpaceOnUse" x="0" y="80" width="80" height="80" color-interpolation-filters="sRGB">
                  <feFlood x="0" y="80" width="16" height="16" flood-color="#20a060" result="cell"/>
                  <feTile in="cell" x="8" y="88" width="64" height="64"/>
                </filter>
              </defs>
              <rect x="4" y="4" width="72" height="72" fill="#d04020" filter="url(#procArith)"/>
              <rect x="84" y="4" width="68" height="68" fill="#c06020" filter="url(#twoInputArith)"/>
              <rect x="84" y="84" width="72" height="72" fill="url(#dispGrad)" filter="url(#nonProcDisp)"/>
              <rect x="0" y="80" width="80" height="80" fill="#000000" filter="url(#subregionTile)"/>
            </svg>
        """.trimIndent().encodeToByteArray()

        val document = parseSvgDocument(svg)
        assertNotNull(document)
        val t1Before = androidTier1FilterExecutions
        val t2Before = androidTier2FilterExecutions
        val accelerated = document!!.render(
            SvgRenderOptions { maxRasterScale = 1f; softwareFiltering = false },
        )!!.bitmap.asAndroidBitmap()
        val t1Count = androidTier1FilterExecutions - t1Before
        val t2Count = androidTier2FilterExecutions - t2Before
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertEquals("Expected Tier 1 GPU execution for procArith", 1, t1Count)
            assertEquals("Expected Tier 2 GPU execution for twoInputArith, nonProcDisp, subregionTile", 3, t2Count)
        }

        val software = document.render(
            SvgRenderOptions { maxRasterScale = 1f; softwareFiltering = true },
        )!!.bitmap.asAndroidBitmap()

        // Verify tight pixel parity on Tier 1 and Tier 2 solid interiors & clipped exterior.
        for ((label, pt) in listOf(
            "procArith" to (40 to 40),
            "twoInputArith" to (120 to 40),
            "subregionTileInside" to (40 to 120),
            "subregionTileOutsideClip" to (2 to 82),
        )) {
            val a = accelerated.getPixel(pt.first, pt.second)
            val s = software.getPixel(pt.first, pt.second)
            for (ch in listOf(
                abs(Color.alpha(a) - Color.alpha(s)),
                abs(Color.red(a) - Color.red(s)),
                abs(Color.green(a) - Color.green(s)),
                abs(Color.blue(a) - Color.blue(s)),
            )) {
                assertTrue(
                    "$label at $pt diff=$ch (accel=${a.toUInt().toString(16)}, sw=${s.toUInt().toString(16)})",
                    ch <= 3,
                )
            }
        }

        // Verify exact coordinate/channel parity on non-procedural feDisplacementMap over smooth gradient interior.
        var maxDispDiff = 0
        for (y in 96 until 144) {
            for (x in 96 until 144) {
                val a = accelerated.getPixel(x, y)
                val s = software.getPixel(x, y)
                maxDispDiff = maxOf(
                    maxDispDiff,
                    abs(Color.alpha(a) - Color.alpha(s)),
                    abs(Color.red(a) - Color.red(s)),
                    abs(Color.green(a) - Color.green(s)),
                    abs(Color.blue(a) - Color.blue(s)),
                )
            }
        }
        assertTrue("Expected non-procedural displacement GPU/CPU interior parity <= 4, got $maxDispDiff", maxDispDiff <= 4)
    }

    @Test
    fun directHardwareCanvasDrawUsesRenderNodeCacheAndTwoTierGpuFilters() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">
              <defs>
                <filter id="twoArith" x="0" y="0" width="100%" height="100%">
                  <feOffset in="SourceGraphic" dx="6" dy="6" result="s"/>
                  <feComposite in="SourceGraphic" in2="s" operator="arithmetic" k1="0" k2="0.5" k3="0.5" k4="0"/>
                </filter>
              </defs>
              <a href="#btn">
                <rect x="16" y="16" width="96" height="96" fill="#d04020" filter="url(#twoArith)"/>
              </a>
            </svg>
        """.trimIndent().encodeToByteArray()

        val document = parseSvgDocument(svg)!!
        val options = SvgRenderOptions { maxRasterScale = 1f }
        val t2Before = androidTier2FilterExecutions

        val usage = HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
        val reader = ImageReader.newInstance(128, 128, PixelFormat.RGBA_8888, 2, usage)
        val renderer = HardwareRenderer().apply {
            isOpaque = false
            setSurface(reader.surface)
        }
        val firstBitmap: AndroidBitmap
        val secondBitmap: AndroidBitmap
        try {
            firstBitmap = renderFrame(renderer, reader, 128, 128) { composeCanvas ->
                val outcome = document.drawResult(composeCanvas, Size(128f, 128f), options)
                assertTrue("First direct draw failed: $outcome", outcome is SvgResult.Success)
                assertEquals(1, (outcome as SvgResult.Success).value.size)
                assertEquals("#btn", outcome.value.single().href)
            }
            assertEquals(0, document.displayListCacheHits)
            assertEquals("Direct draw should execute Tier 2 GPU filter once", 1, androidTier2FilterExecutions - t2Before)

            // Second frame on the same window HardwareRenderer must hit cached RenderNode display list.
            secondBitmap = renderFrame(renderer, reader, 128, 128) { composeCanvas ->
                val outcome = document.drawResult(composeCanvas, Size(128f, 128f), options)
                assertTrue("Second direct draw failed: $outcome", outcome is SvgResult.Success)
                assertEquals(1, (outcome as SvgResult.Success).value.size)
            }
            assertEquals(1, document.displayListCacheHits)
            assertEquals("Cached RenderNode replay must not re-run filter executor", 1, androidTier2FilterExecutions - t2Before)
        } finally {
            renderer.destroy()
            reader.close()
        }

        val software = document.render(
            SvgRenderOptions { maxRasterScale = 1f; softwareFiltering = true },
        )!!.bitmap.asAndroidBitmap()

        // Compare first draw, cached replay, and software reference at the overlapped interior (64, 64).
        val p1 = firstBitmap.getPixel(64, 64)
        val p2 = secondBitmap.getPixel(64, 64)
        val sw = software.getPixel(64, 64)
        assertEquals("Cached RenderNode replay must match first direct draw identically", p1, p2)
        for (ch in listOf(
            abs(Color.alpha(p1) - Color.alpha(sw)),
            abs(Color.red(p1) - Color.red(sw)),
            abs(Color.green(p1) - Color.green(sw)),
            abs(Color.blue(p1) - Color.blue(sw)),
        )) {
            assertTrue("Direct GPU draw vs software diff=$ch (gpu=${p1.toUInt().toString(16)}, sw=${sw.toUInt().toString(16)})", ch <= 3)
        }
        firstBitmap.recycle()
        secondBitmap.recycle()
    }

    private fun renderFrame(
        renderer: HardwareRenderer,
        reader: ImageReader,
        width: Int,
        height: Int,
        draw: (ComposeCanvas) -> Unit,
    ): AndroidBitmap {
        val root = RenderNode("TestDirectRoot").apply {
            setPosition(0, 0, width, height)
            setClipToBounds(true)
        }
        val recording = root.beginRecording(width, height)
        try {
            draw(ComposeCanvas(recording))
        } finally {
            root.endRecording()
        }
        renderer.setContentRoot(root)
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val image = reader.acquireNextImage()!!
        try {
            val hb = image.hardwareBuffer!!
            try {
                val hwBmp = AndroidBitmap.wrapHardwareBuffer(hb, ColorSpace.get(ColorSpace.Named.SRGB))!!
                try {
                    return hwBmp.copy(AndroidBitmap.Config.ARGB_8888, false)!!
                } finally {
                    hwBmp.recycle()
                }
            } finally {
                hb.close()
            }
        } finally {
            image.close()
        }
    }
}
