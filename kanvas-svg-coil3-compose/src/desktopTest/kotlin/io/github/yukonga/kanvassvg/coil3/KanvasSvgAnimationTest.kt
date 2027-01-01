package io.github.yukonga.kanvassvg.coil3

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.yukonga.kanvassvg.SvgRenderOptions
import io.github.yukonga.kanvassvg.SvgStyleSheetLoader
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class KanvasSvgAnimationTest {
    private val smil = """<svg width="100" height="20"><rect width="20" height="20" fill="red">
        <animate attributeName="x" from="0" to="80" dur="1s" fill="freeze"/>
        </rect></svg>"""
    private val css = """<svg width="100" height="20"><style>
        @keyframes fade { from { opacity: 1 } to { opacity: 0 } }
        rect { animation: fade 1s linear infinite }
        </style><rect width="100" height="20" fill="blue"/></svg>"""

    private val loader = ImageLoader.Builder(PlatformContext.INSTANCE)
        .components { add(KanvasSvgDecoder.Factory(renderToBitmap = false)) }
        .build()

    @AfterTest
    fun close() = loader.shutdown()

    @Test
    fun removingCrossfadedImageStopsPlaybackWhileOwnerStaysComposed() {
        val request = ImageRequest.Builder(PlatformContext.INSTANCE)
            .data(css.encodeToByteArray())
            .crossfade(true)
            .build()
        val visible = mutableStateOf(true)
        lateinit var playback: KanvasSvgAnimation
        val scene = ImageComposeScene(100, 20, Density(1f)) {
            playback = rememberKanvasSvgAnimation()
            if (visible.value) {
                AsyncImage(request, null, loader, transform = playback.transform, modifier = Modifier.fillMaxSize())
            }
        }
        try {
            val clock = Frames(scene)
            clock.await { (playback.controller?.currentTimeMillis ?: 0L) > 0L }
            val first = assertNotNull(playback.controller)
            clock.frame(500)
            visible.value = false
            clock.frame()
            val stoppedAt = first.currentTimeMillis
            clock.frame(400)
            assertEquals(stoppedAt, first.currentTimeMillis)
            assertFalse(first.needsFrames)
            assertNull(playback.controller)

            visible.value = true
            clock.await { (playback.controller?.currentTimeMillis ?: 0L) > 0L }
            assertTrue(first !== playback.controller)
            assertEquals(stoppedAt, first.currentTimeMillis)
        } finally {
            scene.close()
        }
        assertNull(playback.controller)
    }

    @Test
    fun externalSheetCanStartPlaybackOnRedraw() {
        val input = """<svg width="100" height="20"><style>@import 'timing.css';</style>
            <rect width="100" height="20"/></svg>""".encodeToByteArray()
        var sheet = "rect { fill: red }"
        val options = SvgRenderOptions {
            styleSheetLoader = SvgStyleSheetLoader { sheet }
        }
        val request = ImageRequest.Builder(PlatformContext.INSTANCE)
            .data(input)
            .kanvasSvg(factory = KanvasSvgDecoder.Factory(renderToBitmap = false, renderOptions = options))
            .build()
        val redraw = mutableStateOf(false)
        lateinit var playback: KanvasSvgAnimation
        val scene = ImageComposeScene(100, 20, Density(1f)) {
            playback = rememberKanvasSvgAnimation()
            AsyncImage(
                model = request,
                contentDescription = null,
                imageLoader = loader,
                transform = playback.transform,
                modifier = Modifier.fillMaxSize().drawWithContent {
                    @Suppress("UNUSED_EXPRESSION")
                    redraw.value
                    drawContent()
                },
            )
        }
        try {
            val clock = Frames(scene)
            clock.await { clock.lastPixel == 0xffff0000.toInt() }
            clock.frame()
            val controller = assertNotNull(playback.controller)
            assertFalse(controller.needsFrames)
            sheet = """@keyframes fade { from { opacity: 1 } to { opacity: 0 } }
                rect { fill: blue; animation: fade 1s linear infinite }"""
            redraw.value = true
            clock.await { controller.currentTimeMillis > 0 }
            controller.pause()
            controller.seekTo(500)
            assertTrue(clock.frame()[1050] ushr 24 in 127..128)
        } finally {
            scene.close()
        }
    }

    @Test
    fun changingLoopUpdatesTheCurrentControllerWithoutRestarting() {
        val input = smil.encodeToByteArray()
        val loop = mutableStateOf(false)
        lateinit var playback: KanvasSvgAnimation
        val scene = ImageComposeScene(100, 20, Density(1f)) {
            playback = rememberKanvasSvgAnimation(autoPlay = false, loop = loop.value)
            AsyncImage(input, null, loader, transform = playback.transform, modifier = Modifier.fillMaxSize())
        }
        try {
            val clock = Frames(scene)
            clock.await { playback.controller != null }
            val controller = assertNotNull(playback.controller)
            controller.seekTo(500)
            loop.value = true
            clock.frame()
            assertTrue(controller.loop)
            assertTrue(controller === playback.controller)
            assertEquals(500L, controller.currentTimeMillis)
            loop.value = false
            clock.frame()
            assertFalse(controller.loop)
        } finally {
            scene.close()
        }
    }

    @Test
    fun requestStylesCanActivateAnOtherwiseStaticAnimation() {
        val input = css.replace("rect { animation: fade 1s linear infinite }", """
            @media (prefers-color-scheme: dark) {
                rect { animation: 1s linear infinite; animation-name: var(--effect, none) }
            }
        """).encodeToByteArray()
        val request = ImageRequest.Builder(PlatformContext.INSTANCE)
            .data(input)
            .kanvasSvg(darkMode = true, cssVariables = mapOf("--effect" to "fade"))
            .build()
        lateinit var playback: KanvasSvgAnimation
        val scene = ImageComposeScene(100, 20, Density(1f)) {
            playback = rememberKanvasSvgAnimation(autoPlay = false)
            AsyncImage(request, null, loader, transform = playback.transform, modifier = Modifier.fillMaxSize())
        }
        try {
            val clock = Frames(scene)
            clock.await { clock.lastPixel == 0xff0000ff.toInt() }
            val controller = assertNotNull(playback.controller)
            controller.seekTo(500)
            assertTrue(clock.frame()[1050] ushr 24 in 127..128)
        } finally {
            scene.close()
        }
    }

    @Test
    fun smilPausesResumesAndStopsAtEnd() {
        val input = smil.encodeToByteArray()
        val active = mutableStateOf(true)
        lateinit var playback: KanvasSvgAnimation
        val scene = ImageComposeScene(100, 20, Density(1f)) {
            playback = rememberKanvasSvgAnimation(active = active.value)
            AsyncImage(input, null, loader, transform = playback.transform, modifier = Modifier.fillMaxSize())
        }
        try {
            val clock = Frames(scene)
            clock.await { playback.controller != null }
            val controller = assertNotNull(playback.controller)
            // The first Coil draw can precede registration with the Compose frame clock.
            clock.await { controller.currentTimeMillis > 0 }
            val pixels = clock.frame(500 - controller.currentTimeMillis)
            assertEquals(500L, controller.currentTimeMillis)
            assertEquals(0xffff0000.toInt(), pixels[1050])
            assertEquals(0, pixels[1005])
            active.value = false
            clock.frame()
            val paused = controller.currentTimeMillis
            clock.frame(3000)
            assertEquals(paused, controller.currentTimeMillis)
            active.value = true
            clock.frame()
            clock.frame()
            assertTrue(controller.currentTimeMillis < paused + 100)
            assertEquals(0xffff0000.toInt(), clock.frame(1000)[1090])
            assertEquals(1000L, controller.currentTimeMillis)
            assertFalse(controller.needsFrames)
        } finally {
            scene.close()
        }
        assertNull(playback.controller)
    }

    @Test
    fun cssSeekRedrawsWhilePausedAndStaticReplacementReleasesTheClock() {
        val input = mutableStateOf(css.encodeToByteArray())
        lateinit var playback: KanvasSvgAnimation
        val scene = ImageComposeScene(100, 20, Density(1f)) {
            playback = rememberKanvasSvgAnimation(autoPlay = false)
            AsyncImage(input.value, null, loader, transform = playback.transform, modifier = Modifier.fillMaxSize())
        }
        try {
            val clock = Frames(scene)
            clock.await { playback.controller != null }
            val controller = assertNotNull(playback.controller)
            assertEquals(0xff0000ff.toInt(), clock.frame()[1050])
            controller.seekTo(500)
            val alpha = clock.frame()[1050] ushr 24
            assertTrue(alpha in 127..128, "Expected half opacity at 500ms, got $alpha")
            assertFalse(controller.needsFrames)
            val static = """<svg width="100" height="20"><rect width="100" height="20" fill="red"/></svg>"""
            input.value = static.encodeToByteArray()
            clock.await { playback.controller == null && clock.lastPixel == 0xffff0000.toInt() }
            assertEquals(0xffff0000.toInt(), clock.frame()[1050])
        } finally {
            scene.close()
        }
    }

    @Test
    fun cssTargetsHaveIndependentClocksAndDetachOnReplacement() {
        val input = css.encodeToByteArray()
        val first = mutableStateOf(input)
        lateinit var playback: KanvasSvgAnimation
        lateinit var second: KanvasSvgAnimation
        val scene = ImageComposeScene(100, 20, Density(1f)) {
            second = rememberKanvasSvgAnimation(autoPlay = false)
            AsyncImage(input, null, loader, transform = second.transform, modifier = Modifier.fillMaxSize())
            playback = rememberKanvasSvgAnimation()
            AsyncImage(first.value, null, loader, transform = playback.transform, modifier = Modifier.fillMaxSize())
        }
        try {
            val clock = Frames(scene)
            clock.await { playback.controller != null && second.controller != null }
            val initial = assertNotNull(playback.controller)
            val independent = assertNotNull(second.controller)
            assertTrue(initial !== independent)
            clock.await { initial.currentTimeMillis > 0 }
            val start = initial.currentTimeMillis
            clock.frame(400)
            assertEquals(start + 400, initial.currentTimeMillis)
            assertEquals(0L, independent.currentTimeMillis)
            first.value = smil.encodeToByteArray()
            clock.await { playback.controller != null && playback.controller !== initial }
            val last = initial.currentTimeMillis
            clock.frame(200)
            assertEquals(last, initial.currentTimeMillis)
        } finally {
            scene.close()
        }
    }

    private class Frames(val scene: ImageComposeScene) {
        var lastPixel = 0
        var time = 0L

        fun frame(ms: Long = 16): IntArray {
            time += ms * 1_000_000
            val pixels = IntArray(2000)
            scene.render(time).toComposeImageBitmap().readPixels(pixels)
            lastPixel = pixels[1050]
            return pixels
        }

        fun await(ready: () -> Boolean) {
            repeat(200) {
                frame()
                if (ready()) return
                Thread.sleep(10)
            }
            error("Animation did not load")
        }
    }
}
