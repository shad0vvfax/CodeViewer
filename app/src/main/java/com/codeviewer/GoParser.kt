package com.codeviewer

/**
 * Structural parser for Go source, driving the viewer's two
 * navigation dropdowns:
 *  - types on the left (Struct / Interface / Type)
 *  - members on the right (Field / Method / Function / Constant /
 *    Variable)
 *
 * Go has no classes; methods are declared on a named type via a
 * receiver (`func (r *Foo) Bar(...)`). The parser routes such
 * declarations to the matching `type Foo struct { ... }` or
 * `type Foo interface { ... }`, mirroring the C++ out-of-class
 * handling. Top-level `func`, `var` and `const` land in the
 * synthetic "(File level)" bucket.
 */
object GoParser : CodeParser {

    private enum class ScopeKind { TYPE, METHOD_OR_BLOCK }

    private val PACKAGE = Regex("""^\s*package\s+(\w+)\s*$""")

    // `type Foo struct {` / `type Foo interface {` / `type Foo[T any] struct {`.
    private val TYPE_BEGIN = Regex(
        """^\s*type\s+(\w+)(?:\s*\[[^]]+])?\s+(struct|interface)\s*\{"""
    )

    // `type Foo bar` or `type Foo = bar` (type alias, no body).
    private val TYPE_ALIAS = Regex(
        """^\s*type\s+(\w+)(?:\s*\[[^]]+])?\s*=?\s*([\w\[\].*]+)\s*$"""
    )

    // `func Foo[T any](a int) (b int, err error) {` - a plain top-level
    // function. The receiver group is captured when present so matchFunc
    // can tell functions from methods.
    private val FUNC_LIKE = Regex(
        """^\s*func\s*(?:\(([^)]*)\)\s*)?(\w+)(?:\s*\[[^]]+])?\s*\(([^)]*)\)(?:\s*\(?([^){]*)\)?)?"""
    )

    // `const Foo = 42` or `const Foo Bar = 42` (single).
    private val CONST_LINE = Regex(
        """^\s*const\s+(\w+)(?:\s+[\w\[\].*]+)?\s*(?:=|$)"""
    )
    // `var Foo Bar` / `var Foo = 42` / `var Foo Bar = 42` (single).
    private val VAR_LINE = Regex(
        """^\s*var\s+(\w+)(?:\s+([\w\[\].*]+))?\s*(?:=|$)"""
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

        // Flatten with nested inside their parent (Go doesn't nest, but
        // keep the walk for symmetry with the other parsers).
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
        val insideMethodOrBlock = topScope == ScopeKind.METHOD_OR_BLOCK
        if (insideMethodOrBlock) return

        if (state.pendingScope == null) {
            TYPE_BEGIN.find(trimmed)?.let { m ->
                val name = m.groupValues[1]
                val kind = when (m.groupValues[2]) {
                    "struct" -> "Struct"
                    "interface" -> "Interface"
                    else -> "Type"
                }
                val qname = buildQualifiedName(state.packageName, name)
                val builder = state.ensureTypeBuilder(name, kind, qname, lineNo)
                state.typeStack.addLast(builder)
                state.pendingScope = ScopeKind.TYPE
                return
            }

            TYPE_ALIAS.matchEntire(trimmed)?.let { m ->
                val name = m.groupValues[1]
                val qname = buildQualifiedName(state.packageName, name)
                // Record aliases too so Jump-to-type works. No body, so
                // don't push a scope; closeAllOpenTypes flushes it at
                // end of file along with every other registered type.
                state.ensureTypeBuilder(name, "Type", qname, lineNo)
                return
            }
        }

        if (state.pendingScope != null) return

        // Top-level `func` / method with receiver.
        FUNC_LIKE.find(trimmed)?.let { m ->
            val recv = m.groupValues[1].trim()
            val name = m.groupValues[2]
            val params = m.groupValues[3].trim()
            val returns = m.groupValues[4].trim().trimEnd('{').trim()
            val sig = buildString {
                if (recv.isNotEmpty()) append('(').append(recv).append(") ")
                append(name).append('(').append(params).append(')')
                if (returns.isNotEmpty()) append(" : ").append(returns)
            }.replace(Regex("\\s+"), " ")

            if (recv.isNotEmpty()) {
                // Method: route to the receiver type. Strip pointer `*`
                // and any trailing name/type args to get the raw type
                // name.
                val recvType = recv.substringAfter(' ').substringBefore('[')
                    .trimStart('*').trim().ifEmpty {
                        recv.trimStart('*').substringBefore('[').trim()
                    }
                if (recvType.matches(Regex("\\w+"))) {
                    val qname = buildQualifiedName(state.packageName, recvType)
                    val target = state.ensureTypeBuilder(recvType, "Struct", qname, lineNo)
                    target.members += MemberNode("Method", name, sig, lineNo)
                }
            } else {
                state.fileLevel += MemberNode("Function", name, sig, lineNo)
            }
            // A `{` later on the line pushes METHOD_OR_BLOCK by default
            // in consumeBraces, so we don't flag opensBody.
            return
        }

        // Inside a type body (struct or interface).
        val currentType = if (topScope == ScopeKind.TYPE) state.typeStack.lastOrNull() else null
        if (currentType != null) {
            matchTypeMember(currentType, trimmed, lineNo)
            return
        }

        // Package-level const / var (single-line form).
        CONST_LINE.find(trimmed)?.let { m ->
            val name = m.groupValues[1]
            state.fileLevel += MemberNode("Constant", name, name, lineNo)
            return
        }
        VAR_LINE.find(trimmed)?.let { m ->
            val name = m.groupValues[1]
            val type = m.groupValues[2].trim()
            val sig = if (type.isNotEmpty()) "$name : $type" else name
            state.fileLevel += MemberNode("Variable", name, sig, lineNo)
            return
        }
    }

    private fun matchTypeMember(type: TypeBuilder, line: String, lineNo: Int) {
        if (type.kind == "Interface") {
            // Interface methods: `Name(args) returnType` or embedded
            // interface name (just an identifier with no parens).
            val m = Regex("""^\s*(\w+)\s*\(([^)]*)\)(?:\s*(?:\(?([^){]*)\)?))?""").find(line)
            if (m != null) {
                val name = m.groupValues[1]
                val params = m.groupValues[2].trim()
                val returns = m.groupValues[3].trim().trimEnd('{').trim()
                val sig = buildString {
                    append(name).append('(').append(params).append(')')
                    if (returns.isNotEmpty()) append(" : ").append(returns)
                }.replace(Regex("\\s+"), " ")
                type.members += MemberNode("Method", name, sig, lineNo)
            }
            return
        }
        // Struct fields: `Name Type` / `Name, Other Type` / `Name Type `tag`"`.
        // Embedded fields are just `Type` with no name - record under
        // the type's own name as the field name too.
        val fieldDecl = Regex("""^\s*(\w+(?:\s*,\s*\w+)*)\s+([\w\[\].*<>]+)""").find(line)
        if (fieldDecl != null) {
            val names = fieldDecl.groupValues[1]
            val fieldType = fieldDecl.groupValues[2]
            for (n in names.split(',').map { it.trim() }) {
                if (n.isNotEmpty()) {
                    type.members += MemberNode("Field", n, "$n : $fieldType", lineNo)
                }
            }
        }
    }

    // ---- state ------------------------------------------------------------

    private class ParseState {
        var packageName: String = ""
        val typeStack = ArrayDeque<TypeBuilder>()
        val scopeStack = ArrayDeque<ScopeKind>()
        val topTypes = mutableListOf<TypeNode>()
        val fileLevel = mutableListOf<MemberNode>()
        var pendingScope: ScopeKind? = null
        private val typeByName = linkedMapOf<String, TypeBuilder>()

        fun ensureTypeBuilder(name: String, kind: String, qname: String, lineNo: Int): TypeBuilder {
            val existing = typeByName[name]
            if (existing != null) return existing
            val b = TypeBuilder(kind, name, qname, lineNo)
            typeByName[name] = b
            return b
        }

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
                }
                i++
            }
        }

        private fun closeTopType() {
            typeStack.removeLastOrNull() ?: return
            // Types are collected via typeByName; don't rebuild into
            // topTypes here, closeAllOpenTypes does the final flattening
            // so a method seen after the type's `}` still finds its
            // target builder.
        }

        fun closeAllOpenTypes() {
            // Flush every type we saw (struct, interface, alias) in the
            // order they were declared.
            for (b in typeByName.values) {
                topTypes += b.build()
            }
        }
    }

    // ---- helpers ----------------------------------------------------------

    private fun buildQualifiedName(pkg: String, leaf: String): String =
        if (pkg.isNotEmpty()) "$pkg.$leaf" else leaf

    // ---- string / comment stripping ---------------------------------------

    private data class StrippedLine(val text: String, val endsInBlockComment: Boolean)

    private fun stripStringsAndComments(
        raw: String,
        startInBlockComment: Boolean
    ): StrippedLine {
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
            if (c == '`') {
                // Raw backtick string - may span multiple lines; since
                // we work line-by-line, treat an unterminated backtick
                // like an open block comment by setting a flag? For
                // simplicity, consume to the next backtick or end of
                // line and accept the imperfection.
                sb.append('`')
                i++
                while (i < n && raw[i] != '`') i++
                if (i < n) { sb.append('`'); i++ }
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
        return StrippedLine(sb.toString(), inBlockComment)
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
        fun build(): TypeNode =
            TypeNode(kind, name, qualifiedName, startLine, members.toList(), nested.toList())
    }
}
