package com.codeviewer

/**
 * Structural parser for Rust source. Drives the viewer's two
 * navigation dropdowns:
 *  - types on the left (Struct / Enum / Trait / Impl / Union / Module /
 *    Type)
 *  - members on the right (Function / Method / Field / EnumVariant /
 *    Constant / Static / TypeAlias)
 *
 * Rust has no classes; methods live inside `impl Foo { ... }` or
 * `impl Trait for Foo { ... }` blocks, both of which this parser
 * emits as Impl types whose members are the contained functions. A
 * top-level `fn` goes in the synthetic "(File level)" bucket.
 * Block comments are nestable, same as Kotlin.
 */
object RustParser : CodeParser {

    private enum class ScopeKind { TYPE, MODULE, METHOD_OR_BLOCK }

    private const val VIS = "(?:pub(?:\\([^)]*\\))?|)"

    // `struct Foo`, `struct Foo<T>`, `struct Foo(...)`, `struct Foo { ... }`.
    private val STRUCT_BEGIN = Regex(
        """^\s*(?:$VIS\s+)?struct\s+(\w+)(?:\s*<[^>]+>)?"""
    )
    // `enum Foo { ... }`.
    private val ENUM_BEGIN = Regex(
        """^\s*(?:$VIS\s+)?enum\s+(\w+)(?:\s*<[^>]+>)?"""
    )
    // `union Foo { ... }`.
    private val UNION_BEGIN = Regex(
        """^\s*(?:$VIS\s+)?union\s+(\w+)(?:\s*<[^>]+>)?"""
    )
    // `trait Foo { ... }`.
    private val TRAIT_BEGIN = Regex(
        """^\s*(?:$VIS\s+)?(?:unsafe\s+)?trait\s+(\w+)(?:\s*<[^>]+>)?"""
    )
    // `impl Foo { ... }` or `impl Trait for Foo { ... }` (optionally generic).
    private val IMPL_BEGIN = Regex(
        """^\s*(?:unsafe\s+)?impl(?:\s*<[^>]+>)?\s+([\w:<>,\s'&?+]+?)(?:\s+for\s+([\w:<>,\s'&?+]+?))?\s*(?:\{|where\b|$)"""
    )
    // `mod foo` / `pub mod foo` / `pub mod foo;` / `mod foo { ... }`.
    private val MOD_BEGIN = Regex(
        """^\s*(?:$VIS\s+)?mod\s+(\w+)"""
    )
    // `type Foo = ...;`.
    private val TYPE_ALIAS = Regex(
        """^\s*(?:$VIS\s+)?type\s+(\w+)(?:\s*<[^>]+>)?\s*=\s*([^;]+);"""
    )

    // Function / method signature. Captures: name, params, return type.
    // May be a prototype (`fn foo();`), a declaration with an expression
    // body (`fn foo() -> i32 { 1 }` has `{`), or without a body in a
    // trait.
    private val FN_LINE = Regex(
        """^\s*(?:$VIS\s+)?(?:async\s+|const\s+|unsafe\s+|extern(?:\s+"[^"]*")?\s+)*fn\s+(\w+)(?:\s*<[^>]+>)?\s*\(([^)]*)\)(?:\s*->\s*([^{;]+))?"""
    )

    // `const FOO: T = ...;`.
    private val CONST_LINE = Regex(
        """^\s*(?:$VIS\s+)?const\s+(\w+)\s*:\s*([^=]+?)\s*(?:=|;)"""
    )
    // `static FOO: T = ...;`.
    private val STATIC_LINE = Regex(
        """^\s*(?:$VIS\s+)?static\s+(?:mut\s+)?(\w+)\s*:\s*([^=]+?)\s*(?:=|;)"""
    )

    override fun parse(source: String): ParseResult {
        val lines = source.split('\n')
        val state = ParseState()

        var blockDepth = 0
        for ((i, raw) in lines.withIndex()) {
            val res = stripStringsAndComments(raw, blockDepth)
            blockDepth = res.endDepth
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
        if (trimmed.startsWith("//") || trimmed.startsWith("#!") || trimmed.startsWith("#[")) return

        val topScope = state.scopeStack.lastOrNull()
        if (topScope == ScopeKind.METHOD_OR_BLOCK) return

        if (state.pendingScope == null) {
            TYPE_ALIAS.find(trimmed)?.let { m ->
                val name = m.groupValues[1]
                val rhs = m.groupValues[2].trim()
                val q = state.qualify(name)
                val b = TypeBuilder("TypeAlias", name, q, lineNo)
                // Record as a nested member of the current scope if any,
                // otherwise top-level. Build immediately (no body).
                state.emitType(b)
                // Also add a signature so hovering the type in the
                // dropdown shows what it aliases.
                b.summary = "= $rhs"
                return
            }

            // Modules.
            MOD_BEGIN.find(trimmed)?.let { m ->
                val name = m.groupValues[1]
                val q = state.qualify(name)
                val b = TypeBuilder("Module", name, q, lineNo)
                state.pushType(b, ScopeKind.MODULE)
                // `mod foo;` - single-line, no body, close now.
                if (trimmed.contains(';') && !trimmed.contains('{')) {
                    state.popPending()
                }
                return
            }

            TRAIT_BEGIN.find(trimmed)?.let { m ->
                val name = m.groupValues[1]
                val q = state.qualify(name)
                state.pushType(TypeBuilder("Trait", name, q, lineNo), ScopeKind.TYPE)
                maybeCloseBodyless(state, trimmed)
                return
            }

            IMPL_BEGIN.find(trimmed)?.let { m ->
                val a = m.groupValues[1].trim()
                val b = m.groupValues[2].trim()
                // `impl Trait for Foo` => name is Foo, show the trait.
                // `impl Foo` => name is Foo, no trait.
                val name: String
                val displayKind: String
                if (b.isNotEmpty()) {
                    name = b.substringBefore('<').trim()
                    displayKind = "Impl"
                    val q = state.qualify("$name (impl $a)")
                    val builder = TypeBuilder(displayKind, "$name : $a", q, lineNo)
                    state.pushType(builder, ScopeKind.TYPE)
                } else {
                    name = a.substringBefore('<').trim()
                    displayKind = "Impl"
                    val q = state.qualify("$name (impl)")
                    val builder = TypeBuilder(displayKind, name, q, lineNo)
                    state.pushType(builder, ScopeKind.TYPE)
                }
                maybeCloseBodyless(state, trimmed)
                return
            }

            STRUCT_BEGIN.find(trimmed)?.let { m ->
                val name = m.groupValues[1]
                val q = state.qualify(name)
                state.pushType(TypeBuilder("Struct", name, q, lineNo), ScopeKind.TYPE)
                // Tuple struct `struct Foo(T, U);` or unit struct
                // `struct Foo;` have no `{` body; close now.
                maybeCloseBodyless(state, trimmed)
                return
            }
            ENUM_BEGIN.find(trimmed)?.let { m ->
                val name = m.groupValues[1]
                val q = state.qualify(name)
                state.pushType(TypeBuilder("Enum", name, q, lineNo), ScopeKind.TYPE)
                maybeCloseBodyless(state, trimmed)
                return
            }
            UNION_BEGIN.find(trimmed)?.let { m ->
                val name = m.groupValues[1]
                val q = state.qualify(name)
                state.pushType(TypeBuilder("Union", name, q, lineNo), ScopeKind.TYPE)
                maybeCloseBodyless(state, trimmed)
                return
            }
        }

        if (state.pendingScope != null) return

        val currentType = if (topScope == ScopeKind.TYPE) state.typeStack.lastOrNull() else null

        // Functions: always matched, but routed to the enclosing scope.
        FN_LINE.find(trimmed)?.let { m ->
            val name = m.groupValues[1]
            val params = m.groupValues[2].trim()
            val returns = m.groupValues[3].trim()
            val sig = buildString {
                append(name).append('(').append(params).append(')')
                if (returns.isNotEmpty()) append(" -> ").append(returns)
            }.replace(Regex("\\s+"), " ")
            val kind = if (currentType != null) "Method" else "Function"
            val node = MemberNode(kind, name, sig, lineNo)
            if (currentType != null) currentType.members += node else state.fileLevel += node
            return
        }

        CONST_LINE.find(trimmed)?.let { m ->
            val name = m.groupValues[1]
            val type = m.groupValues[2].trim()
            val sig = "$name : $type".replace(Regex("\\s+"), " ")
            val node = MemberNode("Constant", name, sig, lineNo)
            if (currentType != null) currentType.members += node else state.fileLevel += node
            return
        }

        STATIC_LINE.find(trimmed)?.let { m ->
            val name = m.groupValues[1]
            val type = m.groupValues[2].trim()
            val sig = "$name : $type".replace(Regex("\\s+"), " ")
            val node = MemberNode("Static", name, sig, lineNo)
            if (currentType != null) currentType.members += node else state.fileLevel += node
            return
        }

        if (currentType != null) {
            when (currentType.kind) {
                "Enum" -> matchEnumVariant(currentType, trimmed, lineNo)
                "Struct", "Union" -> matchStructField(currentType, trimmed, lineNo)
                else -> { /* trait method decls without bodies caught by FN_LINE */ }
            }
        }
    }

    private fun matchEnumVariant(type: TypeBuilder, line: String, lineNo: Int) {
        // `VariantName`, `VariantName(T, U)`, `VariantName { x: T, y: U }`,
        // `VariantName = expr`.
        val m = Regex("""^\s*(\w+)""").find(line) ?: return
        val name = m.groupValues[1]
        // Skip lines that look like keywords / modifiers / method openers.
        if (name in setOf("fn","impl","type","const","static","use","mod","pub","unsafe","trait","struct","enum","union","match","let","return")) return
        type.members += MemberNode("EnumVariant", name, name, lineNo)
    }

    private fun matchStructField(type: TypeBuilder, line: String, lineNo: Int) {
        // `pub name: Type,` / `name: Type`.
        val m = Regex("""^\s*(?:pub(?:\([^)]*\))?\s+)?(\w+)\s*:\s*([^,]+?)\s*,?\s*$""").find(line)
            ?: return
        val name = m.groupValues[1]
        if (name in setOf("fn","impl","type","const","static","use","mod","pub","unsafe","trait","struct","enum","union")) return
        val fieldType = m.groupValues[2].trim()
        type.members += MemberNode("Field", name, "$name : $fieldType", lineNo)
    }

    private fun maybeCloseBodyless(state: ParseState, line: String) {
        // Unit / tuple struct, trait prototype, or `impl Foo` where the
        // line ends on `;` without a body-opening `{`.
        if (!line.contains('{') && line.contains(';') && parensBalanced(line)) {
            state.popPending()
        }
    }

    private fun parensBalanced(line: String): Boolean {
        var d = 0
        for (c in line) when (c) { '(' -> d++; ')' -> d--; }
        return d == 0
    }

    // ---- state ------------------------------------------------------------

    private class ParseState {
        val typeStack = ArrayDeque<TypeBuilder>()
        val scopeStack = ArrayDeque<ScopeKind>()
        val topTypes = mutableListOf<TypeNode>()
        val fileLevel = mutableListOf<MemberNode>()
        var pendingScope: ScopeKind? = null

        fun qualify(name: String): String {
            val outer = typeStack.joinToString("::") { it.name }
            return if (outer.isEmpty()) name else "$outer::$name"
        }

        fun pushType(b: TypeBuilder, scope: ScopeKind) {
            typeStack.addLast(b)
            pendingScope = scope
        }

        /** Emit a bodyless type (type alias, unit struct). */
        fun emitType(b: TypeBuilder) {
            val parent = typeStack.lastOrNull()
            val node = b.build()
            if (parent != null) parent.nested += node else topTypes += node
        }

        fun popPending() {
            val b = typeStack.removeLastOrNull() ?: return
            val node = b.build()
            val parent = typeStack.lastOrNull()
            if (parent != null) parent.nested += node else topTypes += node
            pendingScope = null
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
                            ScopeKind.TYPE, ScopeKind.MODULE -> closeTopType()
                            else -> { }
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

    // ---- string / comment stripping ---------------------------------------

    private data class StrippedLine(val text: String, val endDepth: Int)

    /**
     * Strip comments and strings to blanks while preserving braces,
     * handling Rust's nestable block comments and raw string literals.
     */
    private fun stripStringsAndComments(raw: String, startDepth: Int): StrippedLine {
        val sb = StringBuilder(raw.length)
        var i = 0
        val n = raw.length
        var depth = startDepth
        while (i < n) {
            if (depth > 0) {
                if (i + 1 < n && raw[i] == '/' && raw[i + 1] == '*') {
                    depth++; i += 2; continue
                }
                if (i + 1 < n && raw[i] == '*' && raw[i + 1] == '/') {
                    depth--; i += 2; continue
                }
                i++
                continue
            }
            val c = raw[i]
            if (c == '/' && i + 1 < n && raw[i + 1] == '/') break
            if (c == '/' && i + 1 < n && raw[i + 1] == '*') {
                depth = 1
                i += 2
                continue
            }
            // Raw string r"..." / r#"..."# / br"..." / etc.
            if ((c == 'r' || (c == 'b' && i + 1 < n && raw[i + 1] == 'r')) &&
                isRawStart(raw, i)) {
                var k = i
                if (raw[k] == 'b') k++
                k++ // r
                var hashes = 0
                while (k < n && raw[k] == '#') { hashes++; k++ }
                sb.append('"')
                k++ // opening "
                while (k < n) {
                    if (raw[k] == '"') {
                        var h = 0
                        var kk = k + 1
                        while (h < hashes && kk < n && raw[kk] == '#') { h++; kk++ }
                        if (h == hashes) { k = kk; break }
                    }
                    k++
                }
                sb.append('"')
                i = k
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
                // Char literal or lifetime. Scan a possible char body;
                // if it ends with `'`, treat as char. Otherwise leave
                // the apostrophe in place (lifetime - we don't need to
                // strip anything).
                val end = tryCharLiteralEnd(raw, i)
                if (end > i) {
                    sb.append('\'').append('\'')
                    i = end
                    continue
                }
                sb.append(c)
                i++
                continue
            }
            sb.append(c)
            i++
        }
        return StrippedLine(sb.toString(), depth)
    }

    private fun isRawStart(raw: String, i: Int): Boolean {
        var k = i
        if (raw[k] == 'b') k++
        if (k >= raw.length || raw[k] != 'r') return false
        k++
        while (k < raw.length && raw[k] == '#') k++
        return k < raw.length && raw[k] == '"'
    }

    private fun tryCharLiteralEnd(raw: String, i: Int): Int {
        var j = i + 1
        val n = raw.length
        while (j < n) {
            val ch = raw[j]
            if (ch == '\\' && j + 1 < n) { j += 2; continue }
            if (ch == '\'') return j + 1
            if (ch == '\n') return -1
            j++
        }
        return -1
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
        var summary: String = ""
        fun build(): TypeNode =
            TypeNode(kind, name, qualifiedName, startLine, members.toList(), nested.toList())
    }
}
