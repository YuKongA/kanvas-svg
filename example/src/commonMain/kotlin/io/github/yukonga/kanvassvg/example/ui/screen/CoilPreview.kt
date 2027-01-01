package io.github.yukonga.kanvassvg.example.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter.State
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import io.github.yukonga.kanvassvg.SvgException
import io.github.yukonga.kanvassvg.SvgFailureReason
import io.github.yukonga.kanvassvg.SvgResult
import io.github.yukonga.kanvassvg.SvgSize
import io.github.yukonga.kanvassvg.coil3.KanvasSvgAnimation
import io.github.yukonga.kanvassvg.coil3.kanvasSvg
import io.github.yukonga.kanvassvg.example.CoilPreviewInput

@Composable
internal fun CoilPreview(
    input: CoilPreviewInput,
    contentScale: ContentScale,
    modifier: Modifier,
    animation: KanvasSvgAnimation? = null,
    onResult: (SvgResult<SvgSize>?) -> Unit,
) {
    val context = LocalPlatformContext.current
    val loader = remember(context) { ImageLoader.Builder(context).build() }
    DisposableEffect(loader) { onDispose { loader.shutdown() } }

    // A new factory can change rendering even when the source bytes are identical.
    key(input) {
        val request = remember(context) {
            ImageRequest.Builder(context).data(input.bytes).kanvasSvg(factory = input.decoder).build()
        }
        AsyncImage(
            model = request,
            imageLoader = loader,
            contentDescription = "Coil SVG preview",
            contentScale = contentScale,
            modifier = modifier,
            transform = animation?.transform ?: { it },
            onState = { state ->
                val result = when (state) {
                    is State.Success -> {
                        val image = state.result.image
                        SvgResult.Success(SvgSize(image.width, image.height))
                    }
                    is State.Error -> {
                        val cause = state.result.throwable
                        SvgResult.Failure((cause as? SvgException)?.reason ?: SvgFailureReason.RenderError, cause.message)
                    }
                    else -> null
                }
                onResult(result)
            },
        )
    }
}
