package io.github.yukonga.kanvassvg

private const val MAX_CSS_VARIABLE_DEPTH = 48
private const val MAX_CSS_VARIABLE_VALUE = 65_536

internal class CssVariableBudget {
    private var remaining = SVG_MAX_WORK * 256

    fun spend(work: Int): Boolean {
        if (work > remaining) {
            remaining = 0
            return false
        }
        remaining -= work
        return true
    }
}

internal class CssVariableValue private constructor(
    private val source: String,
    private val start: Int,
    private val end: Int,
    private val references: List<Reference>,
) {
    val hasReferences: Boolean get() = references.isNotEmpty()

    fun allReferences(visit: (String) -> Boolean): Boolean = references.all { reference ->
        visit(reference.name) && (reference.fallback?.allReferences(visit) ?: true)
    }

    fun substitute(budget: CssVariableBudget, lookup: (String) -> String?): String? {
        val reference = references.singleOrNull()
        if (reference != null && reference.start == start && reference.end == end) {
            val replacement = lookup(reference.name)
            if (replacement != null) return replacement.takeIf { budget.spend(it.length + 1) }
        }
        val output = StringBuilder()
        return if (appendTo(output, budget, lookup)) output.toString() else null
    }

    private fun appendTo(output: StringBuilder, budget: CssVariableBudget, lookup: (String) -> String?): Boolean {
        fun append(value: String, from: Int, to: Int): Boolean {
            if (from == to) return true
            val separator = if (output.isEmpty()) "" else cssTokenSeparator(output.last(), value[from])
            val added = to - from + separator.length
            if (added > MAX_CSS_VARIABLE_VALUE - output.length || !budget.spend(added)) return false
            output.append(separator)
            output.append(value, from, to)
            return true
        }
        var from = start
        for (reference in references) {
            if (!budget.spend(1) || !append(source, from, reference.start)) return false
            val replacement = lookup(reference.name)
            if (replacement == null) {
                if (reference.fallback?.appendTo(output, budget, lookup) != true) return false
            } else if (!append(replacement, 0, replacement.length)) return false
            from = reference.end
        }
        return append(source, from, end)
    }

    private class Reference(val name: String, val start: Int, val end: Int, val fallback: CssVariableValue?)

    companion object {
        fun parse(source: String): CssVariableValue? = Parser(source).parse()
    }

    private class Parser(private val source: String) {
        private val cursor = CssCursor(source)

        fun parse(): CssVariableValue? = readValue(end = null, depth = 0)

        private fun readValue(end: Char?, depth: Int): CssVariableValue? {
            val start = cursor.position
            val references = ArrayList<Reference>()
            if (!scan(end, depth, references, declarationValue = true)) return null
            return CssVariableValue(source, start, cursor.position, references)
        }

        private fun scan(end: Char?, depth: Int, references: MutableList<Reference>, declarationValue: Boolean = false): Boolean {
            if (depth > MAX_CSS_VARIABLE_DEPTH) return false
            while (!cursor.ended) {
                val start = cursor.position
                val char = cursor.peek() ?: break
                if (char == end) return true
                when {
                    char in ")]}" -> return false
                    declarationValue && (char == '!' || char == ';') -> return false
                    char == '/' && cursor.peek(1) == '*' -> {
                        cursor.take()
                        cursor.take()
                        while (!cursor.ended && (cursor.peek() != '*' || cursor.peek(1) != '/')) cursor.take()
                        cursor.take()
                        cursor.take()
                    }
                    char == '"' || char == '\'' -> {
                        cursor.take()
                        if (cursor.string(char) == null) return false
                    }
                    char == '#' || char == '@' -> {
                        cursor.take()
                        if (cursor.peek()?.cssNameCharacter() == true || cursor.peek() == '\\') cursor.name() ?: return false
                    }
                    startsNumber() -> if (!skipNumber()) return false
                    startsIdentifier() -> {
                        val function = cursor.name() ?: return false
                        if (cursor.peek() != '(') continue
                        cursor.take()
                        when {
                            function.equals("var", ignoreCase = true) -> {
                                references.add(readReference(start, depth + 1) ?: return false)
                            }
                            function.equals("url", ignoreCase = true) -> {
                                if (!readUrl(depth + 1, references)) return false
                            }
                            else -> if (!readBlock(')', depth + 1, references)) return false
                        }
                    }
                    else -> {
                        cursor.take()
                        val close = when (char) {
                            '(' -> ')'
                            '[' -> ']'
                            '{' -> '}'
                            else -> continue
                        }
                        if (!readBlock(close, depth + 1, references)) return false
                    }
                }
            }
            return end == null
        }

        private fun readBlock(end: Char, depth: Int, references: MutableList<Reference>): Boolean =
            scan(end, depth, references) && cursor.take() == end

        private fun readReference(start: Int, depth: Int): Reference? {
            cursor.skipSpace()
            val name = cursor.name()?.takeIf { it.startsWith("--") && it.length > 2 } ?: return null
            cursor.skipSpace()
            val fallback = if (cursor.peek() == ',') {
                cursor.take()
                readValue(')', depth) ?: return null
            } else null
            if (cursor.take() != ')') return null
            return Reference(name, start, cursor.position, fallback)
        }

        private fun readUrl(depth: Int, references: MutableList<Reference>): Boolean {
            cursor.skipSpace()
            if (cursor.peek() == '"' || cursor.peek() == '\'') return readBlock(')', depth, references)
            while (true) {
                when (val char = cursor.peek()) {
                    null, '"', '\'', '(' -> return false
                    ')' -> {
                        cursor.take()
                        return true
                    }
                    '\\' -> cursor.name() ?: return false
                    else -> {
                        if (char.code in 0..8 || char.code == 11 || char.code in 14..31 || char.code == 127) return false
                        if (cursor.skipSpace()) return cursor.take() == ')'
                        cursor.take()
                    }
                }
            }
        }

        private fun startsIdentifier(offset: Int = 0): Boolean = when (val char = cursor.peek(offset)) {
            '-' -> {
                val next = cursor.peek(offset + 1)
                next == '-' || next == '\\' || next?.cssNameStart() == true
            }
            '\\' -> true
            else -> char?.cssNameStart() == true
        }

        private fun startsNumber(): Boolean {
            val offset = if (cursor.peek() == '+' || cursor.peek() == '-') 1 else 0
            return cursor.peek(offset).cssDigit() || cursor.peek(offset) == '.' && cursor.peek(offset + 1).cssDigit()
        }

        private fun skipNumber(): Boolean {
            if (cursor.peek() == '+' || cursor.peek() == '-') cursor.take()
            while (cursor.peek().cssDigit()) cursor.take()
            if (cursor.peek() == '.' && cursor.peek(1).cssDigit()) {
                cursor.take()
                while (cursor.peek().cssDigit()) cursor.take()
            }
            if (cursor.peek() == 'e' || cursor.peek() == 'E') {
                val offset = if (cursor.peek(1) == '+' || cursor.peek(1) == '-') 2 else 1
                if (cursor.peek(offset).cssDigit()) {
                    repeat(offset) { cursor.take() }
                    while (cursor.peek().cssDigit()) cursor.take()
                }
            }
            return when {
                cursor.peek() == '%' -> {
                    cursor.take()
                    true
                }
                startsIdentifier() -> cursor.name() != null
                else -> true
            }
        }
    }
}

private fun Char?.cssDigit(): Boolean = this != null && this in '0'..'9'
private fun Char.cssNameStart(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this == '_' || code >= 128
private fun Char.cssNameCharacter(): Boolean = cssNameStart() || cssDigit() || this == '-'

// Keep separately tokenized components from becoming a dimension, identifier, or function.
internal fun cssTokenSeparator(left: Char, right: Char): String {
    val separatesTokens = when {
        left.cssNameCharacter() -> right.cssNameCharacter() || right in "%(\\" || left.cssDigit() && right == '.'
        left == '.' || left == '+' -> right.cssDigit()
        left == '#' || left == '@' || left == '\\' -> right.cssNameCharacter() || right == '\\'
        else -> left == '/' && right == '*'
    }
    if (!separatesTokens) return ""
    // A separator must preserve the whitespace requirements around math operators.
    return if (left == '+' || left == '-' || right == '-') "/**/" else " "
}

internal class CssCustomPropertyValue(val value: String, val variables: CssVariableValue?)

internal class CssCustomProperty(
    val name: String,
    val value: String,
    val variables: CssVariableValue?,
    val revertLayer: (() -> CssCustomPropertyValue?)?,
) {
    var index = -1
    var lowLink = 0
    var active = false
}

internal fun resolveCssCustomProperties(
    local: Map<String, CssCustomProperty>, budget: CssVariableBudget, inherited: (String) -> String?,
): Map<String, String?> {
    val computed = HashMap<String, String?>(local.size)
    val stack = ArrayList<CssCustomProperty>()
    var nextIndex = 0

    // Resolve strongly connected components before substitution. Edges from unused fallbacks count too.
    fun visit(property: CssCustomProperty, depth: Int): Boolean {
        if (depth >= MAX_CSS_VARIABLE_DEPTH || !budget.spend(1)) return false
        property.index = nextIndex++
        property.lowLink = property.index
        property.active = true
        stack.add(property)
        var previous: CssCustomPropertyValue? = null
        while (true) {
            var selfReference = false
            val variables = if (previous == null) property.variables else previous.variables
            if (variables != null && !variables.allReferences { name ->
                    if (!budget.spend(1)) return@allReferences false
                    val target = local[name] ?: return@allReferences true
                    selfReference = selfReference || target === property
                    if (target.index < 0) {
                        if (!visit(target, depth + 1)) return@allReferences false
                        property.lowLink = minOf(property.lowLink, target.lowLink)
                    } else if (target.active) {
                        property.lowLink = minOf(property.lowLink, target.index)
                    }
                    true
                }
            ) return false

            if (property.lowLink != property.index || stack.last() !== property || selfReference) break
            val value = if (variables == null) previous?.value ?: property.value else variables.substitute(budget) { name ->
                if (name in local) computed[name] else inherited(name)
            }
            when (value?.trim()?.let(::cssWideKeyword)) {
                "revert-layer" -> {
                    previous = property.revertLayer?.invoke()
                    if (previous == null) {
                        computed[property.name] = inherited(property.name)
                        break
                    }
                    if (!budget.spend(1)) return false
                }
                "inherit", "unset", "revert" -> {
                    computed[property.name] = inherited(property.name)
                    break
                }
                "initial" -> {
                    computed[property.name] = null
                    break
                }
                else -> {
                    computed[property.name] = value
                    break
                }
            }
        }
        if (property.lowLink == property.index) {
            do {
                val member = stack.removeAt(stack.lastIndex)
                member.active = false
                if (member.name !in computed) computed[member.name] = null
            } while (member !== property)
        }
        return true
    }

    for (property in local.values) {
        if (property.index < 0 && !visit(property, 0)) {
            // Unfinished local values still shadow declarations from the parent.
            for (name in local.keys) if (name !in computed) computed[name] = null
            break
        }
    }
    return computed
}

