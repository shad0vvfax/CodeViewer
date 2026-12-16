package com.codeviewer

/**
 * Structural parser for Kotlin source. Drives the viewer's two
 * navigation dropdowns the same way as the other parsers:
 *  - types on the left (Class / Interface / Object / Enum / Record /
 *    Annotation / CompanionObject)
 *  - members on the right (Function / Property / Constructor /
 *    EnumValue)
 *
 * Kotlin differs from the C#/Java parsers mainly in that top-level
 * declarations are legal, so free-standing `fun` / `val` / `var` show
 * up in the synthetic "(File level)" bucket. Nested block comments
 * `/*  /* ... */ */` are handled by stripStringsAndComments.
 */
object KotlinParser : CodeParser {

    private enum class ScopeKind { TYPE, METHOD_OR_BLOCK }

    private val PACKAGE = Regex("""^\s*package\s+([\w.]+)\s*$""")

    // Modifiers that can appear in front of a declaration. Matches
    // Kotlin's modifier list.
    private const val MOD =
        "(?:public|private|protected|internal|open|final|abstract|sealed|data|enum|annotation|value|" +
        "inner|inline|infix|operator|suspend|tailrec|external|override|lateinit|const|expect|actual|" +
        "companion)"

    // `class Foo`, `data class Foo`, `sealed class Foo`, `enum class Foo`,
    // `annotation class Foo`, `value class Foo`, `interface Foo`,
    // `fun interface Foo`, `object Foo`, `companion object` (optionally
    // named). `object` can carry an `: Supertype` after the name but we
    // only need the name token here.
    private val TYPE_BEGIN = Regex(
        """^\s*(?:@\w[\w.:()]*\s*)*(?:$MOD\s+)*(?:(fun)\s+)?(class|interface|object)\s+(\w+)?"""
    )

    // Top-level function / method signatures, including extension
    // functions (`fun Foo.bar(...)`), generic prefixes (`fun <T> ...`),
    // and operator / infix variants. Params list is captured so it can
    // appear in the member signature.
    private val FUN_LINE = Regex(
        """^\s*(?:@\w[\w.:()]*\s*)*(?:$MOD\s+)*fun(?:\s*<[^>]+>)?\s+(?:([\w.<>?]+)\.)?(\w+)\s*\(([^)]*)\)(?:\s*:\s*([^={]+))?"""
    )

    // Property declarations: `val|var name: Type ...`. Captures name
    // and optional explicit type.
    private val PROP_LINE = Regex(
        """^\s*(?:@\w[\w.:()]*\s*)*(?:$MOD\s+)*(val|var)\s+(\w+)(?:\s*:\s*([^={]+?))?(?:\s*=|$|\s*\{)"""
    )

    // Secondary constructor
    private val CONSTRUCTOR = Regex(
        """^\s*(?:@\w[\w.:()]*\s*)*(?:$MOD\s+)*constructor\s*\(([^)]*)\)"""
    )

    override fun parse(source: String): ParseResult {
        val lines = source.split('\n')
        val state = ParseState()

        var inBlockComment = false
        for ((i, raw) in lines.withIndex()) {
            val res = stripStringsAndComments(raw, inBlockComment)
            inBlockComment = res.endsInBlockComment
            val stripped = res.text
            val trimmed = stripped.trim()

            if (trimmed.isNotEmpty()) {
                classifyLine(state, trimmed, i)
            }
            state.consumeBraces(stripped)
        }

        state.closeAllOpenTypes()

        val flat = mutableListOf<TypeNode>()
        fun walk(t: TypeNode) {
            flat += t
            for (n in t.nestedTypes) walk(n)
        }
        for (t in state.topTypes) walk(t)

        return ParseResult(flat.toList(), state.fileLevel.toList())
    }

    private fun classifyLine(state: ParseState, trimmed: String, lineNo: Int) {
        PACKAGE.matchEntire(trimmed)?.let { m ->
            if (state.packageName.isEmpty()) state.packageName = m.groupValues[1]
            return
        }

        val topScope = state.scopeStack.lastOrNull()
        if (topScope == ScopeKind.METHOD_OR_BLOCK) return

        // Type declaration.
        if (state.pendingScope == null) {
            TYPE_BEGIN.find(trimmed)?.let { m ->
                val funInterface = m.groupValues[1] == "fun"
                val kw = m.groupValues[2]
                val nameRaw = m.groupValues[3]
                // `companion object` with no name becomes "Companion".
                val name = when {
                    nameRaw.isNotEmpty() -> nameRaw
                    kw == "object" -> "Companion"
                    else -> return@let null
                }
                val kind = classifyKind(kw, trimmed, funInterface)
                val qname = buildQualifiedName(state.packageName, state.typeStack, name)
                state.typeStack.addLast(TypeBuilder(kind, name, qname, lineNo))
                state.pendingScope = ScopeKind.TYPE
                // Extract primary-constructor val/var parameters as
                // Property members. The constructor may span lines, so
                // this only fires when the `(...)` fits on one line.
                extractPrimaryCtorProps(state.typeStack.last(), trimmed, lineNo)
                // Bodyless one-line declaration: `data class Err(...)`,
                // `object Pending : Super()`, `class Foo<T>`. If there
                // is no `{` on this line, parens are all balanced, and
                // the line doesn't look like it continues onto the next
                // (trailing `:` / `,` / `(` / `<`), the declaration is
                // complete now - close the type so the next line can be
                // another declaration.
                if (!trimmed.contains('{') && parensBalanced(trimmed) &&
                    !continuesToNextLine(trimmed)) {
                    state.closeOneType()
                    state.pendingScope = null
                }
                return
            }
        }

        if (state.pendingScope != null) return

        val insideTypeBody = topScope == ScopeKind.TYPE
        val currentType = if (insideTypeBody) state.typeStack.lastOrNull() else null

        // Enum values: inside an enum body, the first block lists them.
        if (currentType != null && currentType.kind == "Enum" && !currentType.enumBodyDone) {
            val head = trimmed.substringBefore('(').substringBefore(':').substringBefore('{').substringBefore(',').trim()
            if (head.isNotEmpty() && head.matches(Regex("\\w+")) &&
                head !in setOf("public","private","protected","internal","override")) {
                currentType.members += MemberNode("EnumValue", head, head, lineNo)
                val rest = trimmed.substringAfter(',', "")
                for (extra in rest.split(',')) {
                    val name = extra.substringBefore('(').substringBefore(':').substringBefore('{').trim()
                    if (name.isNotEmpty() && name.matches(Regex("\\w+"))) {
                        currentType.members += MemberNode("EnumValue", name, name, lineNo)
                    }
                }
                if (trimmed.contains(';')) currentType.enumBodyDone = true
                return
            }
            if (trimmed.contains(';')) currentType.enumBodyDone = true
        }

        matchMember(trimmed, lineNo)?.let { (node, opensBody) ->
            if (currentType != null) {
                currentType.members += node
            } else {
                state.fileLevel += node
            }
            if (opensBody) state.pendingScope = ScopeKind.METHOD_OR_BLOCK
        }
    }

    private fun classifyKind(kw: String, line: String, funInterface: Boolean): String {
        val head = line.substringBefore(kw)
        return when {
            kw == "interface" -> if (funInterface) "FunInterface" else "Interface"
            kw == "object" -> if ("companion" in head) "CompanionObject" else "Object"
            kw == "class" -> when {
                "data" in head -> "DataClass"
                "sealed" in head -> "SealedClass"
                "enum" in head -> "Enum"
                "annotation" in head -> "Annotation"
                "value" in head -> "ValueClass"
                else -> "Class"
            }
            else -> "Class"
        }
    }

    private fun extractPrimaryCtorProps(builder: TypeBuilder, line: String, lineNo: Int) {
        val open = line.indexOf('(')
        if (open < 0) return
        // Function-type params nest `(` and `)`; scan with a depth counter
        // to find the matching close so `class Foo(val cb: (Int) -> Unit)`
        // keeps its full param list.
        var depth = 1
        var i = open + 1
        while (i < line.length && depth > 0) {
            when (line[i]) {
                '(' -> depth++
                ')' -> depth--
            }
            if (depth == 0) break
            i++
        }
        if (depth != 0) return
        val params = line.substring(open + 1, i)
        if (params.isBlank()) return
        for (raw in splitTopLevel(params, ',')) {
            // Only val / var parameters become properties; plain params
            // are constructor arguments only.
            val m = Regex("""^\s*(?:@\w[\w.:()]*\s*)*(?:$MOD\s+)*(val|var)\s+(\w+)(?:\s*:\s*([^=]+?))?(?:\s*=.*)?\s*$""").find(raw)
                ?: continue
            val name = m.groupValues[2]
            val type = m.groupValues[3].trim()
            val sig = if (type.isNotEmpty()) "$name : $type" else name
            builder.members += MemberNode("Property", name, sig.replace(Regex("\\s+"), " "), lineNo)
        }
    }

    private fun matchMember(line: String, lineNo: Int): Pair<MemberNode, Boolean>? {
        FUN_LINE.find(line)?.let { m ->
            val receiver = m.groupValues[1].trim()
            val name = m.groupValues[2]
            val params = m.groupValues[3].trim()
            val returns = m.groupValues[4].trim().trimEnd(';', '{').trim()
            val label = if (receiver.isNotEmpty()) "$receiver.$name" else name
            val sig = buildString {
                append(label)
                append('(').append(params).append(')')
                if (returns.isNotEmpty()) append(" : ").append(returns)
            }.replace(Regex("\\s+"), " ")
            // No need to flag opensBody: a `{` later on this line is
            // consumed by consumeBraces, which defaults to
            // METHOD_OR_BLOCK when pendingScope is null. Leaving
            // pendingScope null is also what lets interface-style
            // abstract members (`fun foo()`, no `{`, no `;`) not swallow
            // the next sibling member.
            return MemberNode("Function", name, sig, lineNo) to false
        }

        CONSTRUCTOR.find(line)?.let { m ->
            val params = m.groupValues[1].trim()
            val sig = "constructor($params)".replace(Regex("\\s+"), " ")
            return MemberNode("Constructor", "constructor", sig, lineNo) to false
        }

        PROP_LINE.find(line)?.let { m ->
            val keyword = m.groupValues[1]
            val name = m.groupValues[2]
            val type = m.groupValues[3].trim().trimEnd(';')
            val sig = if (type.isNotEmpty()) "$keyword $name : $type" else "$keyword $name"
            // Properties with accessors on the next line don't open a
            // method body in the "ignore everything inside" sense;
            // treat them like fields.
            return MemberNode("Property", name, sig.replace(Regex("\\s+"), " "), lineNo) to false
        }

        return null
    }

    // ---- state ------------------------------------------------------------

    private class ParseState {
        var packageName: String = ""
        val typeStack = ArrayDeque<TypeBuilder>()
        val scopeStack = ArrayDeque<ScopeKind>()
        val topTypes = mutableListOf<TypeNode>()
        val fileLevel = mutableListOf<MemberNode>()
        var pendingScope: ScopeKind? = null

        fun consumeBraces(text: String) {
            var i = 0
            while (i < text.length) {
                when (text[i]) {
                    '{' -> {
                        val kind = pendingScope ?: ScopeKind.METHOD_OR_BLOCK
                        scopeStack.addLast(kind)
                        pendingScope = null
                    }
                    '}' -> {
                        when (scopeStack.removeLastOrNull()) {
                            ScopeKind.TYPE -> closeTopType()
                            else -> { /* METHOD_OR_BLOCK or null */ }
                        }
                    }
                    ';' -> {
                        if (pendingScope == ScopeKind.METHOD_OR_BLOCK) pendingScope = null
                    }
                }
                i++
            }
        }

        private fun closeTopType() {
            val builder = typeStack.removeLastOrNull() ?: return
            val node = builder.build()
            val parent = typeStack.lastOrNull()
            if (parent != null) parent.nested += node else topTypes += node
        }

        fun closeOneType() = closeTopType()

        fun closeAllOpenTypes() {
            while (typeStack.isNotEmpty()) closeTopType()
        }
    }

    private fun parensBalanced(line: String): Boolean {
        var d = 0
        for (c in line) when (c) {
            '(' -> d++
            ')' -> d--
        }
        return d == 0
    }

    private fun continuesToNextLine(line: String): Boolean {
        val tail = line.trimEnd()
        return tail.endsWith(":") || tail.endsWith(",") ||
            tail.endsWith("(") || tail.endsWith("<") || tail.endsWith(".")
    }

    // ---- helpers ----------------------------------------------------------

    private fun buildQualifiedName(
        pkg: String,
        typeStack: ArrayDeque<TypeBuilder>,
        leaf: String
    ): String {
        val outer = typeStack.joinToString(".") { it.name }
        return listOf(pkg, outer, leaf).asSequence().filter { it.isNotEmpty() }.joinToString(".")
    }

    /**
     * Split a param list on commas, ignoring commas inside nested
     * parens or angle-brackets (e.g. `Map<K, V>`).
     */
    private fun splitTopLevel(text: String, delim: Char): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        val sb = StringBuilder()
        for (ch in text) {
            when (ch) {
                '(', '<', '[' -> { depth++; sb.append(ch) }
                ')', '>', ']' -> { depth--; sb.append(ch) }
                delim -> if (depth == 0) {
                    out += sb.toString()
                    sb.setLength(0)
                } else sb.append(ch)
                else -> sb.append(ch)
            }
        }
        if (sb.isNotEmpty()) out += sb.toString()
        return out
    }

    // ---- string / comment stripping ---------------------------------------

    private data class StrippedLine(val text: String, val endsInBlockComment: Boolean)

    /**
     * Strips strings, char literals and comments to blanks while keeping
     * delimiters and braces so brace-depth tracking still works. Kotlin
     * block comments nest; `/*  /* foo */ */` counts as one open.
     * Triple-quoted raw strings `"""..."""` have no `\` escapes.
     */
    private fun stripStringsAndComments(
        raw: String,
        startInBlockComment: Boolean
    ): StrippedLine {
        val sb = StringBuilder(raw.length)
        var i = 0
        val n = raw.length
        var blockDepth = if (startInBlockComment) 1 else 0
        while (i < n) {
            if (blockDepth > 0) {
                if (i + 1 < n && raw[i] == '/' && raw[i + 1] == '*') {
                    blockDepth++; i += 2; continue
                }
                if (i + 1 < n && raw[i] == '*' && raw[i + 1] == '/') {
                    blockDepth--; i += 2; continue
                }
                i++
                continue
            }
            val c = raw[i]
            if (c == '/' && i + 1 < n && raw[i + 1] == '/') break
            if (c == '/' && i + 1 < n && raw[i + 1] == '*') {
                blockDepth = 1
                i += 2
                continue
            }
            // Triple-quoted
            if (c == '"' && i + 2 < n && raw[i + 1] == '"' && raw[i + 2] == '"') {
                sb.append('"')
                i += 3
                while (i + 2 < n) {
                    if (raw[i] == '"' && raw[i + 1] == '"' && raw[i + 2] == '"') {
                        i += 3; break
                    }
                    i++
                }
                sb.append('"')
                continue
            }
            if (c == '"') {
                sb.append('"')
                i++
                while (i < n) {
                    val ch = raw[i]
                    if (ch == '"') { i++; break }
                    if (ch == '\\' && i + 1 < n) { i += 2; continue }
                    if (ch == '\n') break
                    i++
                }
                sb.append('"')
                continue
            }
            if (c == '\'') {
                sb.append('\'')
                i++
                while (i < n) {
                    val ch = raw[i]
                    if (ch == '\\' && i + 1 < n) { i += 2; continue }
                    if (ch == '\'') { i++; break }
                    i++
                }
                sb.append('\'')
                continue
            }
            sb.append(c)
            i++
        }
        return StrippedLine(sb.toString(), blockDepth > 0)
    }

    // ---- type builder -----------------------------------------------------

    private class TypeBuilder(
        val kind: String,
        val name: String,
        val qualifiedName: String,
        val startLine: Int
    ) {
        val members = mutableListOf<MemberNode>()
        val nested = mutableListOf<TypeNode>()
        var enumBodyDone = false
        fun build(): TypeNode =
            TypeNode(kind, name, qualifiedName, startLine, members.toList(), nested.toList())
    }
}
