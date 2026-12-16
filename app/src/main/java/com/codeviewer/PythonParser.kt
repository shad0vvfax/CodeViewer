package com.codeviewer

/**
 * Structural parser for Python source. Drives the viewer's two
 * navigation dropdowns:
 *  - types on the left (Class)
 *  - members on the right (Function / Method / AsyncFunction /
 *    AsyncMethod)
 *
 * Python is indentation-based, so this parser tracks a stack of
 * (kind, indent) frames rather than brace depth. When a line's
 * indent is less-than-or-equal to a frame's indent and the line
 * isn't blank or comment-only, that frame is popped. `def` / `class`
 * inside a Class frame emit a Method / nested Class; the same at
 * module level or inside a function emit a Function / top-level
 * Class.
 *
 * Decorators (`@foo`, `@bar.baz(...)`) accumulate above the next
 * `def` / `class` and show up in the member signature as a leading
 * `@foo` prefix.
 */
object PythonParser : CodeParser {

    // `def name(args) -> T:` or `async def name(args):`.
    private val DEF_LINE = Regex(
        """^\s*(async\s+)?def\s+(\w+)\s*\(([^)]*)\)(?:\s*->\s*([^:]+))?\s*:"""
    )
    // `class Name:` or `class Name(Base, Other):`.
    private val CLASS_LINE = Regex(
        """^\s*class\s+(\w+)(?:\s*\(([^)]*)\))?\s*:"""
    )
    // `@foo`, `@foo.bar`, `@foo(args)`.
    private val DECORATOR = Regex(
        """^\s*@([A-Za-z_][\w.]*)(?:\([^)]*\))?\s*$"""
    )

    private enum class FrameKind { CLASS, DEF }
    private data class Frame(
        val kind: FrameKind,
        val indent: Int,
        val builder: TypeBuilder?
    )

    override fun parse(source: String): ParseResult {
        val lines = source.split('\n')
        val stack = ArrayDeque<Frame>()
        val topTypes = mutableListOf<TypeBuilder>()
        val fileLevel = mutableListOf<MemberNode>()
        val pendingDecorators = mutableListOf<String>()
        var inTripleString = false
        var tripleQuote: Char = '"'

        for ((i, raw) in lines.withIndex()) {
            // Handle multi-line triple-quoted strings that span across
            // lines - skip structural analysis while inside one.
            if (inTripleString) {
                val endIdx = findTripleEnd(raw, tripleQuote)
                if (endIdx >= 0) inTripleString = false
                continue
            }

            // Compute indent (count leading tabs and spaces). Blank /
            // comment-only lines leave the current scope untouched.
            if (raw.isBlank()) continue
            val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            val stripped = raw.substring(indent)
            if (stripped.startsWith("#")) continue

            // Pop frames whose indent >= this line's indent.
            while (stack.isNotEmpty() && stack.last().indent >= indent) {
                closeTopFrame(stack, topTypes)
            }

            // Multi-line triple-quoted string at a new indent level -
            // engage the skip state and move on.
            val stringStart = findTripleStart(stripped)
            if (stringStart != null && !hasTripleEndAfter(stripped, stringStart)) {
                inTripleString = true
                tripleQuote = stripped[stringStart]
                continue
            }

            val decMatch = DECORATOR.matchEntire(stripped)
            if (decMatch != null) {
                pendingDecorators += "@" + decMatch.groupValues[1]
                continue
            }

            val classMatch = CLASS_LINE.find(stripped)
            if (classMatch != null) {
                val name = classMatch.groupValues[1]
                val bases = classMatch.groupValues[2].trim()
                val qname = buildQualifiedName(stack, name)
                val builder = TypeBuilder("Class", name, qname, i)
                if (bases.isNotEmpty()) builder.summary = "($bases)"
                val parent = stack.lastOrNull { it.kind == FrameKind.CLASS }?.builder
                if (parent != null) parent.nested += builder else topTypes += builder
                stack.addLast(Frame(FrameKind.CLASS, indent, builder))
                pendingDecorators.clear()
                continue
            }

            val defMatch = DEF_LINE.find(stripped)
            if (defMatch != null) {
                val async = defMatch.groupValues[1].isNotEmpty()
                val name = defMatch.groupValues[2]
                val params = defMatch.groupValues[3].trim()
                val returns = defMatch.groupValues[4].trim()
                val decPrefix = if (pendingDecorators.isNotEmpty())
                    pendingDecorators.joinToString(" ") + " " else ""
                val sig = buildString {
                    append(decPrefix)
                    append(name).append('(').append(params).append(')')
                    if (returns.isNotEmpty()) append(" -> ").append(returns)
                }.replace(Regex("\\s+"), " ")

                val top = stack.lastOrNull()
                val nestedDirectlyInClass = top != null && top.kind == FrameKind.CLASS
                val insideDef = top != null && top.kind == FrameKind.DEF
                val kind = when {
                    nestedDirectlyInClass && async -> "AsyncMethod"
                    nestedDirectlyInClass -> "Method"
                    async -> "AsyncFunction"
                    else -> "Function"
                }
                val member = MemberNode(kind, name, sig, i)
                when {
                    nestedDirectlyInClass -> top!!.builder!!.members += member
                    !insideDef -> fileLevel += member
                    // Nested function inside a function is left out of
                    // the outline, like most IDE tree views.
                    else -> { /* skip */ }
                }
                stack.addLast(Frame(FrameKind.DEF, indent, null))
                pendingDecorators.clear()
                continue
            }
        }

        while (stack.isNotEmpty()) closeTopFrame(stack, topTypes)

        val flat = mutableListOf<TypeNode>()
        fun walk(b: TypeBuilder) {
            flat += b.build()
            for (n in b.nested) walk(n)
        }
        for (t in topTypes) walk(t)
        return ParseResult(flat.toList(), fileLevel.toList())
    }

    private fun closeTopFrame(stack: ArrayDeque<Frame>, topTypes: MutableList<TypeBuilder>) {
        stack.removeLastOrNull()
    }

    private fun buildQualifiedName(stack: ArrayDeque<Frame>, leaf: String): String {
        val parts = stack.filter { it.kind == FrameKind.CLASS }
            .mapNotNull { it.builder?.name }
        return (parts + leaf).joinToString(".")
    }

    /**
     * Index of a triple-quote that starts a string on `line` but isn't
     * closed on the same line; or `null` if the line stays balanced.
     */
    private fun findTripleStart(line: String): Int? {
        val n = line.length
        var i = 0
        while (i < n) {
            val c = line[i]
            when (c) {
                '#' -> return null
                '"', '\'' -> {
                    if (i + 2 < n && line[i + 1] == c && line[i + 2] == c) {
                        // triple-quote
                        val close = line.indexOf("$c$c$c", i + 3)
                        if (close < 0) return i
                        i = close + 3
                        continue
                    }
                    // single-line string: skip to end quote.
                    var j = i + 1
                    while (j < n) {
                        if (line[j] == '\\' && j + 1 < n) { j += 2; continue }
                        if (line[j] == c) { j++; break }
                        j++
                    }
                    i = j
                }
                else -> i++
            }
        }
        return null
    }

    private fun hasTripleEndAfter(line: String, start: Int): Boolean {
        val c = line[start]
        return line.indexOf("$c$c$c", start + 3) >= 0
    }

    private fun findTripleEnd(line: String, quote: Char): Int =
        line.indexOf("$quote$quote$quote")

    private class TypeBuilder(
        val kind: String,
        val name: String,
        val qualifiedName: String,
        val startLine: Int
    ) {
        val members = mutableListOf<MemberNode>()
        val nested = mutableListOf<TypeBuilder>()
        var summary: String = ""
        fun build(): TypeNode =
            TypeNode(kind, name, qualifiedName, startLine, members.toList(), nested.map { it.build() })
    }
}
