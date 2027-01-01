package io.github.yukonga.kanvassvg.coil3

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import coil3.compose.AsyncImagePainter.State
import io.github.yukonga.kanvassvg.SvgAnimationController
import io.github.yukonga.kanvassvg.rememberAnimatedSvgPainter
import io.github.yukonga.kanvassvg.rememberSvgPainter

/**
 * Remember one instance per AsyncImage and pass [KanvasSvgAnimation.transform] to Coil.
 * Requires KanvasSvgDecoder.Factory(renderToBitmap = false). Other images pass through.
 * Set [active] to false to suspend the frame clock while a retained target is hidden.
 * [autoPlay] initializes each target. Changes to [loop] also apply to the current controller.
 */
@Composable
public fun rememberKanvasSvgAnimation(
    active: Boolean = true,
    autoPlay: Boolean = true,
    loop: Boolean = false,
): KanvasSvgAnimation {
    val animation = remember { KanvasSvgAnimation(autoPlay, loop) }
    animation.bind(active, autoPlay, loop)
    return animation
}

/** A Coil Compose state transform that owns playback for one target at a time. */
public class KanvasSvgAnimation internal constructor(
    private var autoPlay: Boolean,
    private var loop: Boolean,
) {
    private var current by mutableStateOf<Target?>(null)

    /** The current SVG timeline, including an idle timeline waiting for external CSS on a later draw. */
    public val controller: SvgAnimationController? get() = current?.controller

    /**
     * Read this at the AsyncImage or rememberAsyncImagePainter call site so that
     * removing that image also releases playback when Coil wraps the painter.
     */
    public val transform: (State) -> State
        @Composable get() = remember(this) { Binding() }.transform

    private inner class Binding : RememberObserver {
        val transform: (State) -> State = ::transformState

        private fun transformState(state: State): State {
            if (state !is State.Success) return state
            val image = state.result.image as? KanvasSvgImage ?: return state
            // An external sheet can introduce an animation on a later draw.
            if (!image.isAnimated && image.options.styleSheetLoader == null) return state
            return state.copy(painter = Target(this, image, state.painter))
        }

        override fun onRemembered() = Unit

        override fun onForgotten() {
            // Crossfade wraps the painter and can prevent Target.onForgotten from running.
            current?.takeIf { it.owner === this }?.onForgotten()
        }

        override fun onAbandoned() = onForgotten()
    }

    @Composable
    internal fun bind(active: Boolean, autoPlay: Boolean, loop: Boolean) {
        SideEffect {
            this.autoPlay = autoPlay
            this.loop = loop
        }
        val target = current ?: return
        LaunchedEffect(target, loop) { target.controller.loop = loop }
        val painter = if (active) {
            rememberAnimatedSvgPainter(target.controller, target.image.options)
        } else {
            rememberSvgPainter(target.image.document, target.controller.renderOptions(target.image.options))
        }
        DisposableEffect(target, painter) {
            target.delegate = painter
            onDispose { target.delegate = null }
        }
    }

    // Coil notifies the target directly when a request replaces the current painter.
    private inner class Target(
        val owner: Binding,
        val image: KanvasSvgImage,
        val fallback: Painter,
    ) : Painter(), RememberObserver {
        val controller = SvgAnimationController(image.document, autoPlay).apply {
            loop = this@KanvasSvgAnimation.loop
            if (image.options.sampleTimeMillis > 0L) seekTo(image.options.sampleTimeMillis)
        }
        private var resumeOnAttach = false
        var delegate by mutableStateOf<Painter?>(null)
        override val intrinsicSize: Size get() = fallback.intrinsicSize

        override fun DrawScope.onDraw() {
            val bounds = size
            with(delegate ?: fallback) { draw(bounds) }
        }

        override fun onRemembered() {
            if (resumeOnAttach) {
                resumeOnAttach = false
                controller.play()
            }
            current = this
        }

        override fun onForgotten() {
            // A frame can arrive before recomposition cancels the previous painter's driver.
            if (controller.isPlaying) {
                resumeOnAttach = true
                controller.pause()
            }
            if (current === this) current = null
        }

        override fun onAbandoned() = onForgotten()
    }
}
