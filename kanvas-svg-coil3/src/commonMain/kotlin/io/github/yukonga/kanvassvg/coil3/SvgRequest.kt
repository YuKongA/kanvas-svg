package io.github.yukonga.kanvassvg.coil3

import androidx.compose.ui.graphics.Color
import coil3.Extras
import coil3.request.ImageRequest
import coil3.request.Options
import io.github.yukonga.kanvassvg.SvgRenderOptions
import kotlin.uuid.Uuid

private class Presentation(val color: Color?, val dark: Boolean?, val variables: Map<String, String>)
private val presentation = Extras.Key<Presentation?>(null)

/**
 * Overrides the shared decoder's presentation or selects a request-specific [factory].
 * Call after setting a custom memory cache key. CSS variables merge with factory defaults.
 */
public fun ImageRequest.Builder.kanvasSvg(
    currentColor: Color? = null,
    darkMode: Boolean? = null,
    cssVariables: Map<String, String> = emptyMap(),
    factory: KanvasSvgDecoder.Factory? = null,
): ImageRequest.Builder = apply {
    if (factory != null) {
        decoderFactory(factory)
        memoryCacheKeyExtra("kanvas-svg-factory", factory.cacheKey)
    }
    if (currentColor == null && darkMode == null && cssVariables.isEmpty()) return@apply
    val variables = cssVariables.toMap()
    extras[presentation] = Presentation(currentColor, darkMode, variables)
    memoryCacheKeyExtra("kanvas-svg", buildString {
        append(currentColor?.value).append('/').append(darkMode)
        appendVariables(variables)
    })
}

internal fun KanvasSvgDecoder.Factory.svgFactoryCacheKey(): String = with(renderOptions) {
    // Callback results and live interaction snapshots have no stable value key.
    if (imageResolver != null || fontResolver != null || styleSheetLoader != null || interactionState != null) {
        return "instance/${Uuid.random()}"
    }
    buildString {
        append(renderToBitmap).append('/').append(parseOptions.input)
        append('/').append(parseOptions.maxBytes).append('/').append(parseOptions.maxElements).append('/').append(parseOptions.maxDepth)
        append('/').append(viewport).append('/').append(viewBox)
        append('/').append(maxLayoutSide).append('/').append(maxRasterSide).append('/').append(maxRasterScale)
        append('/').append(darkMode).append('/').append(currentColor.value).append('/').append(renderDpi)
        append('/').append(softwareFiltering).append('/').append(displayListCachePolicy).append('/').append(sampleTimeMillis)
        appendField(fragment)
        appendField(additionalCss)
        appendField(defaultFontFamily)
        appendField(preserveAspectRatio)
        appendField(targetId)
        appendVariables(cssVariables)
    }
}

private fun StringBuilder.appendField(value: String?) {
    append('/').append(value?.length ?: -1).append(':')
    if (value != null) append(value)
}

private fun StringBuilder.appendVariables(variables: Map<String, String>) {
    for (name in variables.keys.sorted()) {
        appendField(name)
        appendField(variables.getValue(name))
    }
}

internal fun Options.svgRenderOptions(defaults: SvgRenderOptions): SvgRenderOptions {
    val overrides = extras[presentation] ?: return defaults
    return defaults.newBuilder().apply {
        overrides.color?.let { currentColor = it }
        overrides.dark?.let { darkMode = it }
        cssVariables = cssVariables + overrides.variables
    }.build()
}
