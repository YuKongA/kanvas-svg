package io.github.yukonga.kanvassvg

private const val ICC_FUNCTION = "icc-color("
private const val ICC_SEPARATORS = ",) \t\r\n\u000c"
private const val MAX_ICC_COMPONENTS = 15

internal class SvgColorProfile(
    val node: SvgNode,
    val href: String?,
    val intent: SvgIccIntent,
    val stylesheetUri: String? = null,
    val srgb: Boolean = false,
)

internal fun svgIccProfileName(value: String?): String? = value?.takeIf { name ->
    name.length in 1..256 && name.none { it == '(' || it in ICC_SEPARATORS } && !name.equals("sRGB", true)
}

internal fun svgIccSuffixStart(value: String): Int {
    val offset = value.indexOf(ICC_FUNCTION, ignoreCase = true)
    return if (offset > 0 && value[offset - 1] in " \t\r\n\u000c") offset else -1
}

internal class SvgIccColor(val name: String, val components: DoubleArray, val count: Int) {
    fun srgb(): Int? = if (count == 3) {
        svgPredefinedColor("srgb", components[0], components[1], components[2], 1.0)
    } else null

    companion object {
        fun parse(value: String, start: Int): SvgIccColor? {
            if (value.length - start > 1024 || !value.endsWith(')')) return null
            val cursor = CssCursor(value.substring(start + ICC_FUNCTION.length))
            cursor.skipSpace()
            val name = cursor.until(ICC_SEPARATORS)
            if (!name.equals("sRGB", true) && svgIccProfileName(name) == null) return null
            val components = DoubleArray(MAX_ICC_COMPONENTS)
            var count = 0
            while (!cursor.ended) {
                val whitespace = cursor.skipSpace()
                when (cursor.peek()) {
                    ')' -> {
                        cursor.take()
                        if (count == 0 || !cursor.ended) return null
                        return SvgIccColor(name, components, count)
                    }
                    ',' -> {
                        cursor.take()
                        cursor.skipSpace()
                    }
                    else -> if (!whitespace) return null
                }
                if (count == components.size) return null
                val token = cursor.until(ICC_SEPARATORS)
                if (token.length > 64) return null
                components[count++] = cssNumericValue(token) ?: return null
            }
            return null
        }
    }
}
