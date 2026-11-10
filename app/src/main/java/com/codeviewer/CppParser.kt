package com.codeviewer

/**
 * Basic structural parser for C / C++. Captures namespaces,
 * classes / structs / unions / enums (including `enum class`), and the
 * functions declared inside them or at file scope - enough to drive the
 * two navigation dropdowns. Handles brace nesting after stripping
 * strings, char literals, line and block comments; preprocessor lines
 * are treated as blank for structure purposes.
 *
 * Deliberately simple: no attempt at templates, pointers-to-members,
 * trailing-return syntax, operator overloads, or forward-declaration vs
 * definition disambiguation beyond "is there a `{` opening a body on
 * this logical line?". The goal is the dropdown, not a full AST.
 */
object CppParser : CodeParser {

    private enum class ScopeKind { NAMESPACE, TYPE, METHOD_OR_BLOCK }

    private val NAMESPACE_BLOCK = Regex("""^\s*namespace\s+([\w:]+)\b""")
    private val ANON_NAMESPACE = Regex("""^\s*namespace\s*\{""")

    private const val CLASS_MOD = "(?:final|alignas\\([^)]*\\)|\\[\\[[^]]*]])"
    private val TYPE_BEGIN = Regex(
        """^\s*(?:template\s*<[^>]*>\s*)?(class|struct|union|enum\s+class|enum\s+struct|enum)\s+(?:$CLASS_MOD\s+)*(\w+)"""
    )

    // Function-like: optional template, modifiers and return type, then
    // `name(...)`. Members on a class body line (`void foo();`) and
    // definitions (`void foo() {`) both match; consumeBraces decides
    // whether a body opens.
    private val FUNC_LIKE = Regex(
        """^\s*(?:template\s*<[^>]*>\s*)?(?:(?:inline|static|virtual|explicit|constexpr|consteval|constinit|friend|extern|noexcept|override|final|public|private|protected|[A-Z_][A-Z0-9_]*)\s+)*([\w:<>,\s*&]+?\s+[*&]*)?(\w+|operator\s*\S+)\s*\(([^)]*)\)\s*(?:const|noexcept|override|final|\s)*"""
    )

    private val ACCESS_SPECIFIER = Regex("""^\s*(public|private|protected)\s*:\s*$""")

    override fun parse(source: String): ParseResult {
        val lines = source.split('\n')
        val state = ParseState()

        var inBlockComment = false
        for ((i, raw) in lines.withIndex()) {
            val stripped = stripLine(raw, inBlockComment)
            inBlockComment = stripped.endsInBlockComment
            val line = stripped.text

            // Preprocessor and access-specifier lines contribute nothing
            // to the structural view.
            val trimmed = line.trim()
            if (trimmed.startsWith("#") || ACCESS_SPECIFIER.matches(trimmed)) {
                continue
            }

            if (trimmed.isNotEmpty()) classifyLine(state, trimmed, i)
            state.consumeBraces(line)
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
        val insideMethodOrBlock = state.scopeStack.lastOrNull() == ScopeKind.METHOD_OR_BLOCK
        if (insideMethodOrBlock) return

        if (state.pendingScope == null) {
            ANON_NAMESPACE.find(trimmed)?.let {
                state.namespaceStack.addLast("(anonymous)")
                state.pendingScope = ScopeKind.NAMESPACE
                return
            }
            NAMESPACE_BLOCK.find(trimmed)?.let { m ->
                state.namespaceStack.addLast(m.groupValues[1])
                state.pendingScope = ScopeKind.NAMESPACE
                return
            }
            TYPE_BEGIN.find(trimmed)?.let { m ->
                val kind = normalizeTypeKind(m.groupValues[1].replace(Regex("\\s+"), " "))
                val name = m.groupValues[2]
                val qname = buildQualifiedName(state.namespaceStack, state.typeStack, name)
                val builder = TypeBuilder(kind, name, qname, lineNo)
                // Inline enum body: `enum class E { A, B, C };` declares
                // the type and all its values on one line, so consumeBraces
                // closes the TYPE scope before any enum-value classification
                // runs. Grab the values up front.
                if (kind == "Enum") {
                    val open = trimmed.indexOf('{', m.range.last)
                    val close = if (open >= 0) trimmed.indexOf('}', open) else -1
                    if (open >= 0 && close > open) {
                        val body = trimmed.substring(open + 1, close)
                        for (raw in body.split(',')) {
                            val v = raw.substringBefore('=').trim()
                            if (v.matches(Regex("\\w+"))) {
                                builder.members += MemberNode("EnumValue", v, v, lineNo)
                            }
                        }
                    }
                }
                state.typeStack.addLast(builder)
                state.pendingScope = ScopeKind.TYPE
                return
            }
        }

        val currentType = state.typeStack.lastOrNull()

        if (currentType?.kind == "Enum" && state.pendingScope == null) {
            val valueName = trimmed.substringBefore('=').substringBefore(',').trim().trimEnd('}', ';').trim()
            if (valueName.isNotEmpty() && valueName.matches(Regex("\\w+"))) {
                currentType.members += MemberNode("EnumValue", valueName, valueName, lineNo)
            }
            return
        }

        // Functions: capture whether we are inside a type body or at
        // file / namespace scope.
        FUNC_LIKE.find(trimmed)?.let { m ->
            val retRaw = m.groupValues[1].trim()
            val name = m.groupValues[2].trim()
            val params = m.groupValues[3].trim()
            if (name in KEYWORD_NAMES) return@let
            // No return type AND not a known constructor / destructor
            // pattern means this is probably a call, not a declaration.
            val isDestructor = name.startsWith("~")
            val isCtorOrDtor = currentType != null && (name == currentType.name || name == "~${currentType.name}")
            if (retRaw.isEmpty() && !isCtorOrDtor && !isDestructor && !name.startsWith("operator")) return@let

            val kind = when {
                isDestructor -> "Destructor"
                retRaw.isEmpty() && isCtorOrDtor -> "Constructor"
                else -> "Function"
            }
            val sig = buildString {
                append(name)
                append('(').append(params).append(')')
                if (retRaw.isNotEmpty() && kind == "Function") append(" : ").append(retRaw)
            }.replace(Regex("\\s+"), " ")
            val node = MemberNode(kind, name, sig, lineNo)

            if (currentType != null && state.pendingScope == null) {
                currentType.members += node
            } else if (currentType == null) {
                state.fileLevel += node
            }
            // Mark a pending body - consumeBraces will clear this on a
            // `;` (declaration only) or open it on `{` (definition).
            if (state.pendingScope == null) state.pendingScope = ScopeKind.METHOD_OR_BLOCK
        }
    }

    private val KEYWORD_NAMES = setOf(
        "if","for","while","switch","return","sizeof","typeid","alignof","noexcept",
        "static_cast","dynamic_cast","reinterpret_cast","const_cast","throw","catch",
        "new","delete","do","else","case",
    )

    private class ParseState {
        val namespaceStack = ArrayDeque<String>()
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
                            ScopeKind.NAMESPACE -> {
                                if (namespaceStack.isNotEmpty()) namespaceStack.removeLast()
                            }
                            else -> { /* block */ }
                        }
                    }
                    ';' -> {
                        when (pendingScope) {
                            ScopeKind.TYPE -> { closeTopType(); pendingScope = null }
                            ScopeKind.METHOD_OR_BLOCK -> pendingScope = null
                            ScopeKind.NAMESPACE -> pendingScope = null
                            null -> { /* nothing */ }
                        }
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

        fun closeAllOpenTypes() {
            while (typeStack.isNotEmpty()) closeTopType()
        }
    }

    private fun normalizeTypeKind(raw: String): String = when (raw.lowercase()) {
        "class" -> "Class"
        "struct" -> "Struct"
        "union" -> "Union"
        "enum" -> "Enum"
        "enum class", "enum struct" -> "Enum"
        else -> raw.replaceFirstChar { it.uppercaseChar() }
    }

    private fun buildQualifiedName(
        namespaces: ArrayDeque<String>,
        typeStack: ArrayDeque<TypeBuilder>,
        leaf: String
    ): String {
        val ns = namespaces.joinToString("::")
        val outer = typeStack.joinToString("::") { it.name }
        return listOf(ns, outer, leaf).asSequence().filter { it.isNotEmpty() }.joinToString("::")
    }

    private data class StrippedLine(val text: String, val endsInBlockComment: Boolean)

    private fun stripLine(raw: String, startInBlockComment: Boolean): StrippedLine {
        val sb = StringBuilder(raw.length)
        var i = 0
        val n = raw.length
        var inBlockComment = startInBlockComment
        while (i < n) {
            if (inBlockComment) {
                if (i + 1 < n && raw[i] == '*' && raw[i + 1] == '/') {
                    inBlockComment = false
                    i += 2
                } else {
                    i++
                }
                continue
            }
            val c = raw[i]
            if (c == '/' && i + 1 < n && raw[i + 1] == '/') break
            if (c == '/' && i + 1 < n && raw[i + 1] == '*') {
                inBlockComment = true
                i += 2
                continue
            }
            if (c == '"') {
                sb.append('"')
                i++
                while (i < n) {
                    val ch = raw[i]
                    if (ch == '"') { i++; break }
                    if (ch == '\\' && i + 1 < n) { i += 2; continue }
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
        return StrippedLine(sb.toString(), inBlockComment)
    }

    private class TypeBuilder(
        val kind: String,
        val name: String,
        val qualifiedName: String,
        val startLine: Int,
    ) {
        val members = mutableListOf<MemberNode>()
        val nested = mutableListOf<TypeNode>()
        fun build(): TypeNode =
            TypeNode(kind, name, qualifiedName, startLine, members.toList(), nested.toList())
    }
}
