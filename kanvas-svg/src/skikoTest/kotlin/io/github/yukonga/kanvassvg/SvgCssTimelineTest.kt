package io.github.yukonga.kanvassvg

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.yukonga.kanvassvg.graphics.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SvgCssTimelineTest {
    private val keyframes = "@keyframes tint { from { fill: red } to { fill: blue } }"

    private fun document(content: String): ParsedSvgDocument = assertNotNull(parseSvgDocument(
        """<svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">$content</svg>""",
    ))

    private fun AnimatedSvgPainter.colorAt(x: Int): Color {
        val bitmap = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, bitmap.newCanvas().asComposeCanvas(), Size(40f, 20f)) {
            with(this@colorAt) { draw(size) }
        }
        return bitmap.asImageBitmap().toPixelMap()[x, 10]
    }

    @Test
    fun intrinsicMediaRematchesExistingNamesAndStartsOnlyNewAnimations() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                @keyframes grow { from { width: 40px } to { width: 80px } }
                @keyframes fade { from { fill-opacity: 1 } to { fill-opacity: .5 } }
                svg { animation: grow 1s linear forwards }
                rect { animation: tint 1s linear forwards }
                @media (min-width: 60px) { rect { animation: fade .4s linear forwards, tint 1s linear forwards } }
                @media (min-width: 76px) { rect { animation: tint 1s linear forwards, fade .4s linear forwards } }
            </style>
            <linearGradient id="g"><stop stop-color="lime"/></linearGradient>
            <rect width="100%" height="20"/>
        """)
        val controller = SvgAnimationController(doc)
        val options = SvgRenderOptions { darkMode = true }
        val painter = AnimatedSvgPainter(controller, options)
        controller.seekTo(800L)
        val started = painter.colorAt(10)
        assertEquals(1f, started.alpha)
        assertTrue(started.red in 0.19f..0.21f && started.blue in 0.79f..0.81f)
        controller.seekTo(1000L)
        val reordered = painter.colorAt(10)
        assertTrue(reordered.alpha in 0.74f..0.76f && reordered.blue == 1f)
        assertEquals(reordered, assertNotNull(doc.render(controller.renderOptions(options))).bitmap.toPixelMap()[10, 10])
        assertTrue(controller.needsFrames)
        controller.advance(0L)
        controller.advance(500_000_000L)
        assertEquals(1200L, controller.currentTimeMillis)
        assertFalse(controller.needsFrames)
    }

    @Test
    fun smilViewportCanIntroduceTheFirstApplicableKeyframes() = svgRasterTest {
        val doc = document("""
            <style>@media (min-width: 80px) { $keyframes rect { animation: tint 400ms linear forwards } }</style>
            <animate attributeName="width" from="40" to="80" dur=".25s" fill="freeze"/>
            <rect width="100%" height="20" fill="lime"/>
        """)
        assertEquals(650L, doc.animationDurationMillis)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        assertEquals(Color.Green, painter.colorAt(10))
        controller.advance(0L)
        controller.advance(250_000_000L)
        assertEquals(Color.Red, painter.colorAt(10))
        assertTrue(controller.needsFrames)
        controller.advance(700_000_000L)
        assertEquals(Color.Blue, painter.colorAt(10))
        assertEquals(650L, controller.currentTimeMillis)
        assertFalse(controller.needsFrames)
    }

    @Test
    fun timingExpansionCannotCancelDrawingOrDiscardTheLastSuccessfulSample() = svgRasterTest {
        val tree = buildString {
            append("""<g id="n0"><rect width="1" height="1"/></g>""")
            for (i in 1..14) append("""<g id="n$i"><use href="#n${i-1}"/><use href="#n${i-1}"/></g>""")
        }
        val doc = document("""
            <style>@import 'opacity.css'; $keyframes #visible { animation: tint .4s linear forwards }</style>
            <defs>$tree<linearGradient id="g"/></defs>
            <rect id="visible" width="40" height="20"/>
            <g id="large" opacity="0"><svg viewBox="0 0 0 0"><use href="#n14"/></svg></g>
        """)
        assertEquals(400L, doc.animationDurationMillis)
        var sheet: String? = null
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller, SvgRenderOptions { styleSheetLoader = SvgStyleSheetLoader { sheet } })
        assertEquals(Color.Red, painter.colorAt(20))
        // The zero viewBox still skips the subtree during painting even if timing expansion hits its budget.
        sheet = "#large { opacity: 1 }"
        assertEquals(Color.Red, painter.colorAt(20))
        assertTrue(controller.needsFrames)
        controller.advance(0L)
        controller.advance(500_000_000L)
        assertEquals(Color.Blue, painter.colorAt(20))
        assertFalse(controller.needsFrames)
    }

    @Test
    fun animatedOpacityRevealsTheRunningDescendantAndItsResourceClock() = svgRasterTest {
        val doc = document("""
            <style>
                @keyframes show { from { opacity: 0 } to { opacity: 1 } }
                @keyframes dye { from { solid-color: red } to { solid-color: blue } }
            </style>
            <solidColor id="ink" style="animation: dye 1s linear forwards"/>
            <solidColor id="unused" style="animation: dye 1s linear infinite"/>
            <g style="animation: show .25s step-end forwards"><rect width="40" height="20" fill="url(#ink)"/></g>
        """)
        assertTrue(doc.isAnimated)
        assertEquals(1000L, doc.animationDurationMillis)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        assertEquals(Color.Transparent, painter.colorAt(20))
        controller.advance(0L)
        controller.advance(500_000_000L)
        val half = painter.colorAt(20)
        assertTrue(half.red in 0.49f..0.51f && half.blue in 0.49f..0.51f)
        controller.advance(1_200_000_000L)
        assertEquals(Color.Blue, painter.colorAt(20))
        assertFalse(controller.needsFrames)
    }

    @Test
    fun solidColorOnlyDrivesItsReferencingInterval() = svgRasterTest {
        val doc = document("""
            <style>
                @keyframes dye { from { solid-color: red } to { solid-color: blue } }
                @keyframes release { from { fill: url(#ink) } to { fill: lime } }
            </style>
            <solidColor id="ink" style="animation: dye 1s linear infinite"/>
            <rect width="40" height="20" style="animation: release .5s step-end forwards"/>
        """)
        assertEquals(500L, doc.animationDurationMillis)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        controller.advance(0L)
        controller.advance(250_000_000L)
        val quarter = painter.colorAt(20)
        assertTrue(quarter.red in 0.74f..0.76f && quarter.blue in 0.24f..0.26f)
        controller.advance(600_000_000L)
        assertEquals(Color.Green, painter.colorAt(20))
        assertFalse(controller.needsFrames)
    }

    @Test
    fun switchAcceptsEmbeddedFontsAndLocalFaceAliasesWithoutExternalLoads() = svgRasterTest {
        for (family in listOf("FixtureFace", "FixtureAlias")) {
            val doc = document("""
                <style>$keyframes</style>
                <defs>
                    <font id="font" horiz-adv-x="10"><font-face font-family="FixtureFace" units-per-em="10"/></font>
                    <font-face font-family="FixtureAlias"><font-face-src><font-face-uri href="#font"/></font-face-src></font-face>
                </defs>
                <switch>
                    <rect requiredFonts="$family" width="40" height="20" style="animation: tint .4s linear forwards"/>
                    <rect width="40" height="20" fill="lime"/>
                </switch>
            """)
            assertEquals(400L, doc.animationDurationMillis, family)
            val controller = SvgAnimationController(doc)
            val painter = AnimatedSvgPainter(controller)
            assertTrue(controller.needsFrames)
            assertEquals(Color.Red, painter.colorAt(20))
            controller.advance(0L)
            controller.advance(500_000_000L)
            assertEquals(Color.Blue, painter.colorAt(20))
            assertFalse(controller.needsFrames)
        }
    }

    @Test
    fun strokeAndMarkerDependenciesFollowSampledWidthAndVertexCount() = svgRasterTest {
        val resources = """
            <style>
                $keyframes
                @keyframes dye { from { stop-color: red } to { stop-color: blue } }
                @keyframes widen { from { stroke-width: 0 } to { stroke-width: 8px } }
            </style>
            <defs>
                <linearGradient id="g"><stop style="animation: dye 1s linear infinite"/></linearGradient>
                <marker id="dot" markerUnits="userSpaceOnUse" markerWidth="10" markerHeight="10" refX="5" refY="5">
                    <rect width="10" height="10" style="animation: tint 1s linear infinite"/>
                </marker>
            </defs>
        """
        for (shape in listOf(
            """<rect width="40" height="20" stroke="url(#g)" stroke-width="0"/>""",
            """<line x2="40" marker-mid="url(#dot)"/>""",
            """<path d="M0 10H40" marker-mid="url(#dot)"/>""",
            """<polyline points="0,10 40,10" marker-mid="url(#dot)"/>""",
        )) {
            val doc = document(resources + shape)
            assertFalse(doc.isAnimated, shape)
            assertFalse(SvgAnimationController(doc).needsFrames, shape)
        }
        val stroke = """<rect width="40" height="20" fill="none" stroke="url(#g)" style="animation: widen .25s step-end forwards"/>"""
        val marker = """<path d="M0 10H40" marker-mid="url(#dot)">
            <set attributeName="d" to="M0 10H20H40" begin=".25s" dur=".1s" fill="freeze"/>
        </path>"""
        for ((shape, x) in listOf(stroke to 1, marker to 20)) {
            val doc = document(resources + shape)
            assertNull(doc.animationDurationMillis, shape)
            val controller = SvgAnimationController(doc)
            val painter = AnimatedSvgPainter(controller)
            assertEquals(Color.Transparent, painter.colorAt(x))
            controller.advance(0L)
            controller.advance(500_000_000L)
            val half = painter.colorAt(x)
            assertTrue(half.red in 0.49f..0.51f && half.blue in 0.49f..0.51f, shape)
            assertTrue(controller.needsFrames, shape)
        }
    }

    @Test
    fun contextPaintFollowsTheSelectedUseHostThroughNestedUsesAndMarkers() = svgRasterTest {
        val definitions = """
            <style>@keyframes dye { from { stop-color: red } to { stop-color: blue } }</style>
            <linearGradient id="g"><stop style="animation: dye 400ms linear forwards"/></linearGradient>
            <linearGradient id="unused"><stop style="animation: dye 1s infinite"/></linearGradient>
        """
        val direct = """
            <defs><rect id="ink" width="40" height="20" fill="context-fill" stroke="none"/></defs>
            <use href="#ink" fill="url(#g)" stroke="url(#unused)"/>
        """
        val nested = """
            <defs>
                <rect id="ink" width="40" height="20" fill="context-stroke" stroke="none"/>
                <use id="host" href="#ink" stroke="context-fill"/>
            </defs>
            <use href="#host" fill="url(#g)" stroke="url(#unused)"/>
        """
        val marker = """
            <defs>
                <marker id="dot" markerUnits="userSpaceOnUse" markerWidth="10" markerHeight="10" refX="5" refY="5">
                    <rect width="10" height="10" fill="context-stroke"/>
                </marker>
                <path id="host" d="M0 0L20 10" fill="none" stroke="context-stroke" stroke-opacity="0" marker-end="url(#dot)"/>
            </defs>
            <use href="#host" fill="url(#unused)" stroke="url(#g)"/>
        """
        for (shape in listOf(direct, nested, marker)) {
            val doc = document(definitions + shape)
            assertEquals(400L, doc.animationDurationMillis, shape)
            val controller = SvgAnimationController(doc)
            val painter = AnimatedSvgPainter(controller)
            assertTrue(controller.needsFrames)
            assertEquals(Color.Red, painter.colorAt(20), shape)
            controller.advance(0L)
            controller.advance(500_000_000L)
            assertEquals(Color.Blue, painter.colorAt(20), shape)
            assertFalse(controller.needsFrames)
        }
        val ignored = document(definitions + """
            <defs><rect id="ink" width="40" height="20" fill="lime" stroke="none"/></defs>
            <use href="#ink" fill="url(#g)" stroke="url(#unused)"/>
        """)
        assertFalse(ignored.isAnimated)
    }

    @Test
    fun frozenSmilAndCssCanSelectAnIndefinitelyAnimatingGradient() = svgRasterTest {
        val definitions = """
            <style>
                @keyframes dye { from { stop-color: red } to { stop-color: blue } }
                @keyframes select { from { fill: lime } to { fill: url(#g) } }
            </style>
            <linearGradient id="g"><stop style="animation: dye 1s linear infinite"/></linearGradient>
        """
        val smil = """<rect width="40" height="20" fill="lime">
            <set attributeName="fill" to="url(#g)" dur=".25s" fill="freeze"/>
        </rect>"""
        val css = """<rect width="40" height="20" style="animation: select .25s step-end forwards"/>"""
        for (shape in listOf(smil, css)) {
            val controller = SvgAnimationController(document(definitions + shape))
            assertNull(controller.document.animationDurationMillis, shape)
            assertNull(controller.document.animationDurationMillis(SvgRenderOptions { darkMode = true }), shape)
            val painter = AnimatedSvgPainter(controller)
            controller.advance(0L)
            controller.advance(250_000_000L)
            val quarter = painter.colorAt(20)
            assertTrue(quarter.red in 0.74f..0.76f && quarter.blue in 0.24f..0.26f, shape)
            assertTrue(controller.needsFrames, shape)
            controller.advance(500_000_000L)
            assertEquals(500L, controller.currentTimeMillis)
            val half = painter.colorAt(20)
            assertTrue(half.red in 0.49f..0.51f && half.blue in 0.49f..0.51f, shape)
        }
        for (sheet in listOf(null, "rect { stroke: none }")) {
            val controller = SvgAnimationController(document("""<style>@import 'extra.css';</style>""" + definitions + css))
            var loads = 0
            val options = SvgRenderOptions {
                styleSheetLoader = SvgStyleSheetLoader { loads++; sheet }
            }
            assertNull(controller.document.animationDurationMillis(options))
            assertEquals(1, loads)
            val painter = AnimatedSvgPainter(controller, options)
            val initialLoads = loads
            controller.advance(0L)
            controller.advance(250_000_000L)
            assertEquals(initialLoads, loads)
            val quarter = painter.colorAt(20)
            assertTrue(quarter.red in 0.74f..0.76f && quarter.blue in 0.24f..0.26f)
            assertEquals(initialLoads + 1, loads)
            controller.advance(500_000_000L)
            assertEquals(500L, controller.currentTimeMillis)
            assertTrue(controller.needsFrames)
        }
        val temporary = SvgAnimationController(document(definitions + smil.replace("fill=\"freeze\"", "fill=\"remove\"")))
        assertEquals(250L, temporary.document.animationDurationMillis)
        val painter = AnimatedSvgPainter(temporary)
        assertEquals(Color.Red, painter.colorAt(20))
        temporary.advance(0L)
        temporary.advance(250_000_000L)
        assertEquals(Color.Green, painter.colorAt(20))
        assertFalse(temporary.needsFrames)

        for (mode in listOf("infinite", "forwards")) {
            val released = document(definitions.replace("infinite", mode) + """
                <style>@keyframes release { from { fill: url(#g) } to { fill: lime } }</style>
                <rect width="40" height="20" style="animation: release .25s step-end forwards"/>
            """)
            assertEquals(250L, released.animationDurationMillis)
            assertEquals(250L, released.animationDurationMillis(SvgRenderOptions { darkMode = true }))
            val controller = SvgAnimationController(released)
            val changing = AnimatedSvgPainter(controller)
            assertEquals(Color.Red, changing.colorAt(20))
            controller.advance(0L)
            controller.advance(500_000_000L)
            assertEquals(250L, controller.currentTimeMillis)
            assertFalse(controller.needsFrames)
            assertEquals(Color.Green, changing.colorAt(20))
        }
    }

    @Test
    fun attachingAnExistingInputContextKeepsItsOwnTransition() = svgRasterTest {
        val doc = document("""<rect width="40" height="20"/>""")
        val controller = SvgAnimationController(doc, autoPlay = false)
        val options = SvgRenderOptions {
            additionalCss = "rect { fill: red; transition: fill 1s linear } rect:hover { fill: blue }"
        }
        controller.advance(0L)
        controller.pointerMove(10f, 10f, options)
        controller.advance(500_000_000L)
        val half = assertNotNull(doc.render(controller.renderOptions(options))).bitmap.toPixelMap()[10, 10]
        assertTrue(half.red in 0.49f..0.51f && half.blue in 0.49f..0.51f)
        val other = AnimatedSvgPainter(controller, SvgRenderOptions { additionalCss = "rect { fill: lime }" })
        assertEquals(Color.Green, other.colorAt(10))
        val painter = AnimatedSvgPainter(controller, options.newBuilder().apply { maxRasterScale = 1f }.build())
        assertEquals(half, painter.colorAt(10))
        assertTrue(controller.needsFrames)
        controller.advance(1_000_000_000L)
        assertEquals(Color.Blue, painter.colorAt(10))
        assertFalse(controller.needsFrames)
    }

    @Test
    fun newStyleContextsDoNotInheritAnUnrelatedHoverClock() = svgRasterTest {
        val controller = SvgAnimationController(document("""<rect width="40" height="20"/>"""), autoPlay = false)
        val hover = SvgRenderOptions { additionalCss = "$keyframes rect:hover { animation: tint 1s linear forwards }" }
        val always = SvgRenderOptions { additionalCss = "$keyframes rect { animation: tint 1s linear forwards }" }
        controller.seekTo(400L)
        controller.pointerMove(10f, 10f, hover)
        controller.seekTo(600L)
        assertTrue(AnimatedSvgPainter(controller, always).colorAt(10).blue in 0.59f..0.61f)
        assertTrue(AnimatedSvgPainter(controller, hover).colorAt(10).blue in 0.19f..0.21f)
    }

    @Test
    fun currentColorIncludingTheDefaultSeparatesTransitionContexts() = svgRasterTest {
        val doc = document("""
            <style>rect { fill: currentColor; transition: fill 1s linear } rect:hover { fill: blue }</style>
            <rect width="40" height="20"/>
        """)
        val controller = SvgAnimationController(doc, autoPlay = false)
        val original = AnimatedSvgPainter(controller)
        val red = SvgRenderOptions { currentColor = Color.Red }
        val fading = AnimatedSvgPainter(controller, red)
        val unchanged = AnimatedSvgPainter(controller, SvgRenderOptions { currentColor = Color.Blue })
        controller.advance(0L)
        controller.pointerMove(10f, 10f, red)
        controller.advance(500_000_000L)
        val half = fading.colorAt(10)
        assertTrue(half.red in 0.49f..0.51f && half.blue in 0.49f..0.51f)
        val defaultHalf = original.colorAt(10)
        assertTrue(defaultHalf.red == 0f && defaultHalf.blue in 0.49f..0.51f)
        assertEquals(Color.Blue, unchanged.colorAt(10))
        original.close()
        fading.close()
        assertFalse(controller.needsFrames)
    }

    @Test
    fun sharedPaintersResolveAndRetireOnlyTheirOwnTransitions() = svgRasterTest {
        val doc = document("""<rect width="40" height="20"/>""")
        val fading = SvgRenderOptions {
            additionalCss = "rect { fill: red; transition: all 1s linear } rect:hover { fill: blue }"
        }
        val instant = SvgRenderOptions { additionalCss = "rect { fill: lime } rect:hover { fill: yellow }" }
        for (input in listOf(fading, instant)) {
            val controller = SvgAnimationController(doc, autoPlay = false)
            val a = AnimatedSvgPainter(controller, fading)
            val b = AnimatedSvgPainter(controller, instant)
            assertEquals(Color.Red, a.colorAt(10))
            assertEquals(Color.Green, b.colorAt(10))
            controller.advance(0L)
            controller.pointerMove(10f, 10f, input)
            assertTrue(controller.needsFrames)
            assertEquals(Color.Red, a.colorAt(10))
            assertEquals(Color.Yellow, b.colorAt(10))
            controller.advance(500_000_000L)
            val half = a.colorAt(10)
            assertTrue(half.red in 0.49f..0.51f && half.blue in 0.49f..0.51f)
            assertEquals(Color.Yellow, b.colorAt(10))
            controller.pointerDown(10f, 10f, if (input === fading) instant else fading)
            assertEquals(half, a.colorAt(10))
            assertEquals(Color.Yellow, b.colorAt(10))
            if (input === fading) {
                a.close()
                assertFalse(controller.needsFrames)
                assertEquals(Color.Yellow, b.colorAt(10))
            } else {
                b.close()
                assertTrue(controller.needsFrames)
                controller.advance(1_000_000_000L)
                assertEquals(Color.Blue, a.colorAt(10))
                assertFalse(controller.needsFrames)
            }
        }
    }

    @Test
    fun finiteAnimationsStopOnTheFirstSampleOutsideTheActiveInterval() = svgRasterTest {
        fun endpoint(timing: String, end: Long) {
            val doc = document("""
                <style>$keyframes rect { fill: lime; animation: tint $timing step-end }</style>
                <rect width="40" height="20"/>
            """)
            assertEquals(end, doc.animationDurationMillis, timing)
            val controller = SvgAnimationController(doc)
            val painter = AnimatedSvgPainter(controller)
            controller.advance(0L)
            controller.advance((end - 1) * 1_000_000L)
            assertEquals(Color.Red, painter.colorAt(20), timing)
            assertTrue(controller.needsFrames, timing)
            controller.advance((end + 1) * 1_000_000L)
            assertEquals(end, controller.currentTimeMillis, timing)
            assertEquals(Color.Green, painter.colorAt(20), timing)
            assertFalse(controller.needsFrames, timing)
        }
        endpoint("100.4ms", 101L)
        endpoint(".2s .1s", 300L)
        endpoint(".1s 3", 300L)
        endpoint(".1s -.1s 3", 200L)
        endpoint("100.6ms -.2ms", 101L)
        val ended = document("""
            <style>$keyframes rect { fill: lime; animation: tint .1ms -.3ms 3 step-end }</style>
            <rect width="40" height="20"/>
        """)
        val controller = SvgAnimationController(ended)
        assertFalse(controller.needsFrames)
        assertEquals(Color.Green, AnimatedSvgPainter(controller).colorAt(20))
    }

    @Test
    fun exactIterationAndStepBoundariesChooseTheFollowingInterval() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                @keyframes jump { from { x: 0px } to { x: 100px } }
                #moving { animation: jump 1s steps(100) 3 }
                #cycle { animation: tint .1s 4 linear }
            </style>
            <rect id="moving" width="1" height="20" fill="red"/>
            <rect id="cycle" width="10" height="20" fill="none"/>
        """)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        controller.seekTo(290L)
        assertEquals(Color.Red, painter.colorAt(29))
        assertEquals(Color.Transparent, painter.colorAt(28))
        controller.seekTo(300L)
        assertEquals(Color.Red, painter.colorAt(5))
        controller.seekTo(2010L)
        assertEquals(Color.Red, painter.colorAt(1))
        assertEquals(Color.Transparent, painter.colorAt(0))
    }

    @Test
    fun pausedDelayAndFractionalTransitionKeepSubMillisecondPrecision() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                #animated { fill: lime; animation: tint 100.4ms 50ms step-end }
                #animated:hover { animation-play-state: paused }
                #transition { fill: red; transition: fill 100.4ms step-end .4ms }
                svg:hover #transition { fill: blue }
            </style>
            <rect id="animated" width="20" height="20"/>
            <rect id="transition" x="20" width="20" height="20"/>
            <set attributeName="opacity" to="1" dur=".15s"/>
        """)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        controller.advance(0L)
        controller.advance(20_000_000L)
        controller.pointerMove(10f, 10f)
        controller.advance(120_000_000L)
        assertEquals(Color.Green, painter.colorAt(10))
        assertEquals(Color.Red, painter.colorAt(30))
        controller.advance(121_000_000L)
        assertEquals(Color.Blue, painter.colorAt(30))
        controller.pointerMove(30f, 10f)
        controller.advance(251_000_000L)
        assertEquals(Color.Red, painter.colorAt(10))
        assertTrue(controller.needsFrames)
        controller.advance(252_000_000L)
        assertEquals(Color.Green, painter.colorAt(10))
        assertEquals(252L, controller.currentTimeMillis)
        assertFalse(controller.needsFrames)
    }

    @Test
    fun rejectedPressDoesNotCommitBubbledEventsHoverOrAClickTarget() = svgRasterTest {
        val ends = (1..64).joinToString(";") { "${it}s" }
        val sets = """<set attributeName="fill" to="blue" begin="heavy.mousedown" end="$ends"/>""".repeat(1000)
        val doc = document("""
            <style>#heavy:hover { fill: yellow } #heavy:active { fill: blue }</style>
            <rect id="heavy" width="20" height="20" fill="red">$sets</rect>
            <rect id="safe" x="20" width="20" height="20" fill="red">
                <set attributeName="fill" to="blue" begin="heavy.click" dur="1s"/>
                <set attributeName="fill" to="lime" begin="safe.click" dur="1s"/>
            </rect>
        """)
        val controller = SvgAnimationController(doc, autoPlay = false)
        val painter = AnimatedSvgPainter(controller)
        controller.pointerDown(5f, 10f)
        assertEquals(Color.Red, painter.colorAt(5))
        controller.pointerUp(5f, 10f)
        assertEquals(Color.Yellow, painter.colorAt(5))
        assertEquals(Color.Red, painter.colorAt(25))
        controller.pointerDown(25f, 10f)
        controller.pointerUp(25f, 10f)
        assertEquals(Color.Green, painter.colorAt(25))
        controller.pointerDown(5f, 10f)
        assertEquals(Color.Green, painter.colorAt(25))
        assertEquals(Color.Red, painter.colorAt(5))
        assertFalse(controller.needsFrames)
        controller.play()
        controller.advance(0L)
        controller.advance(1_200_000_000L)
        assertEquals(1000L, controller.currentTimeMillis)
        assertEquals(Color.Red, painter.colorAt(25))
    }

    @Test
    fun referencedGradientStopsDriveFramesAtRootInDefsAndThroughTemplates() = svgRasterTest {
        val gradient = """<linearGradient id="ink"><stop style="animation: dye 400ms linear forwards"/></linearGradient>"""
        for (server in listOf(gradient, "<defs>$gradient</defs>",
            """<defs><linearGradient id="ink" href="#base"/>${gradient.replace("ink", "base")}</defs>""")) {
            val doc = document("""
                <style>@keyframes dye { from { stop-color: red } to { stop-color: blue } }</style>
                $server
                <linearGradient id="unused"><stop style="animation: dye 1s infinite"/></linearGradient>
                <rect width="40" height="20" fill="url(#ink) lime"/>
            """)
            val controller = SvgAnimationController(doc)
            val painter = AnimatedSvgPainter(controller)
            assertEquals(400L, doc.animationDurationMillis)
            assertTrue(controller.needsFrames)
            assertEquals(Color.Red, painter.colorAt(20))
            controller.advance(0L)
            controller.advance(500_000_000L)
            assertEquals(Color.Blue, painter.colorAt(20))
            assertEquals(400L, controller.currentTimeMillis)
            assertFalse(controller.needsFrames)
        }
    }

    @Test
    fun onlyReferencedClipsMasksFiltersPatternsAndMarkersDriveTheirPaint() = svgRasterTest {
        fun checkPaint(server: String, shape: String, before: Color, after: Color) {
            val doc = document("""
                <style>
                    $keyframes
                    @keyframes crop { from { width: 10px } to { width: 40px } }
                    @keyframes flood { from { flood-color: red } to { flood-color: blue } }
                </style>
                <defs>
                    $server
                    <mask id="unused"><rect width="40" height="20" style="animation: tint 1s infinite"/></mask>
                </defs>
                $shape
            """)
            assertEquals(350L, doc.animationDurationMillis, server)
            val controller = SvgAnimationController(doc)
            val painter = AnimatedSvgPainter(controller)
            assertEquals(before, painter.colorAt(20), server)
            controller.advance(0L)
            controller.advance(500_000_000L)
            assertEquals(after, painter.colorAt(20), server)
            assertFalse(controller.needsFrames, server)
        }
        val cropped = """<rect width="10" height="20" fill="white" style="animation: crop 350ms linear forwards"/>"""
        val tinted = """<rect width="40" height="20" style="animation: tint 350ms linear forwards"/>"""
        checkPaint("""<clipPath id="clip">$cropped</clipPath>""",
            """<rect width="40" height="20" fill="red" clip-path="url(#clip)"/>""", Color.Transparent, Color.Red)
        checkPaint("""<mask id="mask">$cropped</mask>""",
            """<rect width="40" height="20" fill="red" mask="url(#mask)"/>""", Color.Transparent, Color.Red)
        checkPaint("""<filter id="filter"><feFlood style="animation: flood 350ms linear forwards"/></filter>""",
            """<rect width="40" height="20" filter="url(#filter)"/>""", Color.Red, Color.Blue)
        checkPaint("""<pattern id="tile" width="1" height="1">$tinted</pattern>""",
            """<rect width="40" height="20" fill="url(#tile)"/>""", Color.Red, Color.Blue)
        checkPaint("""<marker id="dot" markerWidth="40" markerHeight="20" refX="20" refY="10">$tinted</marker>""",
            """<path d="M0 10 H20" marker-end="url(#dot)"/>""", Color.Red, Color.Blue)
    }

    @Test
    fun hoverStartsANewClockAfterTheDocumentHasStoppedAndRestartsOnReentry() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                #always { animation: tint 1s linear forwards }
                #late:hover { animation: tint 200ms linear 100ms forwards }
            </style>
            <rect id="always" width="20" height="20"/>
            <rect id="late" x="20" width="20" height="20" fill="lime"/>
        """)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        controller.advance(0L)
        controller.advance(1_000_000_000L)
        assertFalse(controller.needsFrames)
        controller.pointerMove(30f, 10f)
        assertTrue(controller.needsFrames)
        assertEquals(Color.Green, painter.colorAt(30))
        assertEquals(Color.Blue, painter.colorAt(10))
        controller.advance(2_000_000_000L)
        controller.advance(2_100_000_000L)
        assertEquals(Color.Red, painter.colorAt(30))
        controller.advance(2_400_000_000L)
        assertEquals(1300L, controller.currentTimeMillis)
        assertEquals(Color.Blue, painter.colorAt(30))
        assertFalse(controller.needsFrames)
        controller.pointerExit()
        controller.pointerMove(30f, 10f)
        assertTrue(controller.needsFrames)
        assertEquals(Color.Green, painter.colorAt(30))
    }

    @Test
    fun pauseHoldsAnInstanceDuringDelayAndActiveTimeWhileItsSiblingKeepsRunning() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                rect { animation: tint 800ms linear 200ms forwards; animation-play-state: var(--play, running) }
                use:hover { --play: paused }
            </style>
            <defs><rect id="ink" width="20" height="20" fill="lime"/></defs>
            <use href="#ink"/><use href="#ink" x="20"/>
        """)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        controller.advance(0L)
        controller.advance(100_000_000L)
        controller.pointerMove(5f, 5f)
        controller.advance(300_000_000L)
        controller.pointerExit()
        assertEquals(Color.Green, painter.colorAt(5))
        controller.advance(400_000_000L)
        assertEquals(Color.Red, painter.colorAt(5))
        controller.advance(800_000_000L)
        val halfway = painter.colorAt(5)
        assertTrue(halfway.red in 0.49f..0.51f && halfway.blue in 0.49f..0.51f)
        controller.pointerMove(5f, 5f)
        controller.advance(1_000_000_000L)
        assertEquals(halfway, painter.colorAt(5))
        assertEquals(Color.Blue, painter.colorAt(25))
        assertFalse(controller.needsFrames)
        controller.pointerExit()
        assertEquals(halfway, painter.colorAt(5))
        assertTrue(controller.needsFrames)
        controller.advance(1_500_000_000L)
        controller.advance(2_000_000_000L)
        assertEquals(1400L, controller.currentTimeMillis)
        assertEquals(Color.Blue, painter.colorAt(5))
        assertFalse(controller.needsFrames)
    }

    @Test
    fun duplicateNamesMatchExistingInstancesFromTheEndOfTheAnimationList() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                rect { animation: tint 1s linear forwards }
                rect:hover { animation: tint 1s linear forwards, tint 1s linear forwards paused }
            </style>
            <rect width="40" height="20"/>
        """)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        controller.advance(0L)
        controller.advance(500_000_000L)
        val halfway = painter.colorAt(10)
        assertTrue(halfway.red in 0.49f..0.51f && halfway.blue in 0.49f..0.51f)
        controller.pointerMove(10f, 10f)
        controller.advance(1_600_000_000L)
        assertEquals(1500L, controller.currentTimeMillis)
        assertEquals(halfway, painter.colorAt(10))
        controller.pointerExit()
        controller.advance(2_000_000_000L)
        controller.advance(2_500_000_000L)
        assertEquals(2000L, controller.currentTimeMillis)
        assertEquals(Color.Blue, painter.colorAt(10))
    }

    @Test
    fun standaloneAndMountedPainterLifetimesDoNotReplaceEachOther() = svgRasterTest {
        val doc = document("""<style>$keyframes</style><rect width="40" height="20"/>""")
        val controller = SvgAnimationController(doc)
        val long = SvgRenderOptions { additionalCss = "rect { animation: tint 1s linear infinite }" }
        val short = SvgRenderOptions { additionalCss = "rect { animation: tint 400ms linear forwards }" }
        val first = AnimatedSvgPainter(controller, long)
        val second = AnimatedSvgPainter(controller, short)
        val mounted = AnimatedSvgPainter(controller, long, managed = true)
        mounted.attach()
        first.close()
        first.close()
        controller.advance(0L)
        controller.advance(500_000_000L)
        assertTrue(controller.needsFrames)
        assertEquals(Color.Blue, second.colorAt(20))
        val halfway = mounted.colorAt(20)
        assertTrue(halfway.red in 0.49f..0.51f && halfway.blue in 0.49f..0.51f)
        mounted.close()
        assertFalse(controller.needsFrames)
        assertFalse(controller.isPlaying)
        assertEquals(500L, controller.currentTimeMillis)
        controller.play()
        assertEquals(0L, controller.currentTimeMillis)
        assertTrue(controller.needsFrames)
        assertEquals(Color.Red, second.colorAt(20))
        controller.advance(1_000_000_000L)
        controller.advance(1_500_000_000L)
        assertFalse(controller.isPlaying)
        assertEquals(Color.Blue, second.colorAt(20))
        val last = AnimatedSvgPainter(controller, long)
        val detachStatic = controller.attachPainter(SvgRenderOptions.Default)
        assertTrue(controller.needsFrames)
        last.close()
        assertFalse(controller.needsFrames)
        detachStatic()
        second.close()
        assertFalse(controller.needsFrames)
    }

    @Test
    fun nestedUseMeasuresEachHostAndStopsOnlyTheCyclicBranch() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                .ink { animation: tint 1s linear forwards; animation-duration: var(--time) }
                defs .ink { animation-iteration-count: infinite }
                .unused { animation: tint 1s infinite }
            </style>
            <defs>
                <rect id="ink" class="ink" width="20" height="20"/>
                <symbol id="stamp" viewBox="0 0 20 20"><use href="#ink"/></symbol>
                <g id="pair"><use href="#cycle"/><use href="#stamp" width="20" height="20"/></g>
                <use id="cycle" href="#pair"/>
                <rect class="unused" width="40" height="20"/>
            </defs>
            <use href="#pair" style="--time: 200ms"/>
            <use href="#pair" x="20" style="--time: 600ms"/>
        """)
        assertTrue(doc.isAnimated)
        assertEquals(600L, doc.animationDurationMillis)
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller)
        assertTrue(controller.needsFrames)
        controller.advance(0L)
        controller.advance(300_000_000L)
        assertEquals(Color.Blue, painter.colorAt(10))
        val halfway = painter.colorAt(30)
        assertTrue(halfway.red in 0.45f..0.55f && halfway.blue in 0.45f..0.55f)
        controller.advance(900_000_000L)
        assertEquals(600L, controller.currentTimeMillis)
        assertFalse(controller.needsFrames)
    }

    @Test
    fun hiddenInvalidAndUnreferencedInstancesDoNotDriveFrames() = svgRasterTest {
        val doc = document("""
            <style>$keyframes rect { animation: tint 1s infinite }</style>
            <defs><rect id="box" width="40" height="20"/><use id="cyclic" href="#cyclic"/></defs>
            <symbol id="unused"><rect width="40" height="20"/></symbol>
            <use href="#box" display="none"/>
            <use href="#cyclic"/>
            <use href="#missing"/>
            <switch><circle r="8"/><use href="#box"/></switch>
        """)
        assertFalse(doc.isAnimated)
        assertEquals(0L, doc.animationDurationMillis)
        assertFalse(SvgAnimationController(doc).needsFrames)
    }

    @Test
    fun painterAppliesAdditionalCssAndCanSuppressAnInfiniteDocumentAnimation() = svgRasterTest {
        val doc = document("""
            <style>$keyframes rect { animation: tint 1s infinite }</style>
            <rect width="40" height="20" fill="red"/>
        """)
        val controller = SvgAnimationController(doc)
        val driving = derivedStateOf { controller.needsFrames }
        assertTrue(driving.value)
        val stopped = AnimatedSvgPainter(controller, SvgRenderOptions { additionalCss = "rect { animation: none }" })
        Snapshot.sendApplyNotifications()
        assertFalse(driving.value)
        assertEquals(Color.Red, stopped.colorAt(10))
        val painter = AnimatedSvgPainter(controller, SvgRenderOptions {
            additionalCss = "rect { animation: tint 250ms linear 100ms forwards }"
        })
        Snapshot.sendApplyNotifications()
        assertTrue(driving.value)
        controller.advance(0L)
        controller.advance(500_000_000L)
        assertEquals(350L, controller.currentTimeMillis)
        assertEquals(Color.Blue, painter.colorAt(10))
        assertFalse(controller.needsFrames)
        controller.play()
        assertEquals(0L, controller.currentTimeMillis)
        assertTrue(controller.needsFrames)
    }

    @Test
    fun externalSheetsAreFreshForEachPainterAndRenderSample() = svgRasterTest {
        val doc = document("""<style>@import 'timing.css';</style><rect width="40" height="20"/>""")
        var sheet = "$keyframes rect { animation: tint 400ms linear forwards }"
        var loads = 0
        val options = SvgRenderOptions {
            styleSheetLoader = SvgStyleSheetLoader { loads++; if (it == "timing.css") sheet else null }
        }
        val controller = SvgAnimationController(doc)
        assertFalse(controller.needsFrames)
        val painter = AnimatedSvgPainter(controller, options)
        assertTrue(controller.needsFrames)
        controller.advance(0L)
        controller.advance(500_000_000L)
        assertEquals(400L, controller.currentTimeMillis)
        assertFalse(controller.needsFrames)
        assertEquals(Color.Blue, painter.colorAt(10))
        sheet = "$keyframes rect { animation: tint 800ms linear infinite }"
        val beforeDraw = loads
        val revision = controller.revision
        val halfway = painter.colorAt(10)
        assertTrue(halfway.red in 0.49f..0.51f && halfway.blue in 0.49f..0.51f)
        assertEquals(beforeDraw + 1, loads)
        assertEquals(revision, controller.revision)
        assertTrue(controller.needsFrames)
        controller.advance(1_000_000_000L)
        controller.advance(1_400_000_000L)
        assertEquals(800L, controller.currentTimeMillis)
        assertEquals(Color.Red, painter.colorAt(10))
        sheet = "rect { fill: lime }"
        assertEquals(Color.Green, painter.colorAt(10))
        assertFalse(controller.needsFrames)
        controller.play()
        val still = AnimatedSvgPainter(controller, options)
        assertFalse(controller.needsFrames)
        assertEquals(Color.Green, still.colorAt(10))
        assertFalse(doc.isAnimated)
        still.close()
        painter.close()
        val afterClose = loads
        controller.pointerMove(5f, 5f)
        assertEquals(afterClose, loads)
    }

    @Test
    fun lateExternalHoverLoadsEachSheetOncePerPointerActionAndDetaches() = svgRasterTest {
        val doc = document("""<style>@import 'input.css'; rect:active { stroke: black }</style><rect width="40" height="20"/>""")
        var calls = 0
        val options = SvgRenderOptions {
            styleSheetLoader = SvgStyleSheetLoader {
                calls++
                "$keyframes rect:hover { animation: tint 400ms linear forwards }"
            }
        }
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller, options)
        controller.seekTo(900L)
        val before = calls
        controller.pointerMove(5f, 5f, options)
        assertEquals(before + 1, calls)
        assertTrue(controller.needsFrames)
        assertEquals(Color.Red, painter.colorAt(10))
        controller.advance(0L)
        controller.advance(500_000_000L)
        assertEquals(1300L, controller.currentTimeMillis)
        assertEquals(Color.Blue, painter.colorAt(10))
        painter.close()
        val detached = calls
        controller.pointerExit()
        controller.pointerDown(5f, 5f)
        assertEquals(detached, calls)
    }

    @Test
    fun hoverCanPauseAndRestartAnOtherwiseInfiniteAnimation() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                rect { animation: tint 1s infinite }
                rect:hover { animation-play-state: paused }
            </style>
            <rect width="40" height="20"/>
        """)
        val controller = SvgAnimationController(doc)
        assertTrue(controller.needsFrames)
        controller.pointerMove(5f, 5f)
        assertFalse(controller.needsFrames)
        controller.pointerExit()
        assertTrue(controller.needsFrames)
    }

    @Test
    fun readmePainterNeverActivatesOrLoadsCallerStyles() = svgRasterTest {
        val doc = assertNotNull(parseSvgDocument(
            """<svg width="40" height="20"><rect width="40" height="20" fill="red"/></svg>""",
            SvgParseOptions { input = SvgInput.Readme },
        ))
        val controller = SvgAnimationController(doc)
        val painter = AnimatedSvgPainter(controller, SvgRenderOptions {
            additionalCss = "@import 'theme.css'; $keyframes rect { animation: tint 1s infinite; fill: blue }"
            styleSheetLoader = SvgStyleSheetLoader { error("External stylesheet requested in Readme mode") }
        })
        assertFalse(controller.needsFrames)
        assertEquals(Color.Red, painter.colorAt(10))
    }

    @Test
    fun mediaTargetAndCustomPropertiesActivateOtherwiseStaticPaint() = svgRasterTest {
        val doc = document("""
            <style>
                $keyframes
                @media (min-width: 60px) and (prefers-color-scheme: dark) {
                    rect:target { animation: tint 320ms linear forwards; animation-name: var(--name, none) }
                }
            </style>
            <rect id="swatch" width="40" height="20" fill="red"/>
        """)
        val controller = SvgAnimationController(doc, autoPlay = false)
        val options = SvgRenderOptions { viewport = SvgSize(80, 20); darkMode = true; targetId = "swatch" }
        val withoutName = AnimatedSvgPainter(controller, options)
        controller.play()
        assertFalse(controller.needsFrames)
        assertEquals(Color.Red, withoutName.colorAt(10))
        controller.pause()
        val painter = AnimatedSvgPainter(controller, options.newBuilder().apply {
            cssVariables = mapOf("--name" to "tint")
        }.build())
        assertFalse(controller.needsFrames)
        controller.play()
        assertTrue(controller.needsFrames)
        controller.advance(0L)
        controller.advance(400_000_000L)
        assertEquals(320L, controller.currentTimeMillis)
        assertEquals(Color.Blue, painter.colorAt(10))
        assertFalse(controller.needsFrames)
    }

    @Test
    fun intrinsicMediaAndMountedPainterLifetimesSetTheSharedEnd() = svgRasterTest {
        val doc = document("""
            <style>$keyframes @media (min-width: 40px) { rect { animation: tint 100ms linear } }</style>
            <rect width="40" height="20"/>
        """)
        assertEquals(100L, doc.animationDurationMillis)
        val controller = SvgAnimationController(doc)
        val detachShort = controller.attachPainter(SvgRenderOptions { viewport = SvgSize(20, 20) })
        assertFalse(controller.needsFrames)
        val detachLong = controller.attachPainter(SvgRenderOptions { additionalCss = "rect { animation: tint 600ms }" })
        assertTrue(controller.needsFrames)
        controller.advance(0L)
        controller.advance(200_000_000L)
        assertEquals(200L, controller.currentTimeMillis)
        assertTrue(controller.needsFrames)
        detachLong()
        assertFalse(controller.needsFrames)
        detachShort()
        controller.seekTo(0L)
        assertTrue(controller.needsFrames)
    }

    @Test
    fun eventEndsAreRecomputedAfterSeekAndLoopAndNeverShortenCss() = svgRasterTest {
        val doc = document("""
            <rect id="button" width="20" height="20"/>
            <rect x="20" width="20" height="20">
                <animate attributeName="opacity" from="1" to="0" begin="button.click" dur="1s"/>
            </rect>
        """)
        val controller = SvgAnimationController(doc)
        val options = SvgRenderOptions { additionalCss = "$keyframes #button { animation: tint 500ms linear forwards }" }
        val painter = AnimatedSvgPainter(controller, options)
        fun click() {
            controller.pointerDown(5f, 5f, options)
            controller.pointerUp(5f, 5f, options)
        }
        controller.advance(0L)
        controller.advance(200_000_000L)
        click()
        controller.advance(800_000_000L)
        assertEquals(800L, controller.currentTimeMillis)
        assertTrue(controller.needsFrames)
        assertEquals(Color.Blue, painter.colorAt(10))
        controller.seekTo(100L)
        controller.advance(1_300_000_000L)
        assertEquals(500L, controller.currentTimeMillis)
        assertFalse(controller.needsFrames)
        click()
        assertTrue(controller.needsFrames)
        controller.loop = true
        controller.advance(2_000_000_000L)
        controller.advance(3_100_000_000L)
        assertEquals(100L, controller.currentTimeMillis)
        controller.loop = false
        controller.advance(3_700_000_000L)
        assertEquals(500L, controller.currentTimeMillis)
        assertFalse(controller.needsFrames)
    }
}
