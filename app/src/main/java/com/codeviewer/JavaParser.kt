package com.codeviewer

/**
 * Structural parser for Java source, driving the viewer's two
 * navigation dropdowns: types on the left (Class / Interface / Enum /
 * Record / Annotation), members on the right (Method / Constructor /
 * Field / EnumValue).
 *
 * Brace-depth based, same shape as CsharpParser. The main differences:
 * Java has a single file-scoped `package` declaration rather than C#'s
 * nested-or-file-scoped namespace, no properties / events / indexers,
 * no `struct`, and annotations are arbitrary `@Foo(...)` prefixes that
 * can span multiple arg-parens.
 */
object JavaParser : CodeParser {

    private enum class ScopeKind { TYPE, METHOD_OR_BLOCK }

    private val PACKAGE = Regex("""^\s*package\s+([\w.]+)\s*;""")

    private const val TYPE_MOD =
        "(?:public|private|protected|static|abstract|final|sealed|non-sealed|strictfp)"
    private val TYPE_BEGIN = Regex(
        """^\s*(?:@\w[\w.]*(?:\([^)]*\))?\s*)*(?:$TYPE_MOD\s+)*(class|interface|enum|record|@interface)\s+(\w+)(?:\s*<[^>]+>)?""",
    )

    private const val MEMBER_MOD =
        "(?:public|private|protected|static|final|abstract|synchronized|native|strictfp|default|transient|volatile)"

    // Method or constructor: optional annotations, optional modifiers,
    // optional generic prefix `<T>`, optional return type, name, params.
    // Anything after the `)` (throws, trailing `;`, same-line `{`) is
    // left for consumeBraces to sort out.
    private val METHOD_LIKE = Regex(
        """^\s*(?:@\w[\w.]*(?:\([^)]*\))?\s*)*(?:$MEMBER_MOD\s+)*(?:<[^>]+>\s+)?(?:([\w<>?\[\],.\s]+?)\s+)?(\w+)\s*(<[^>]+>)?\s*\(([^)]*)\)"""
    )

    private val FIELD = Regex(
        """^\s*(?:@\w[\w.]*(?:\([^)]*\))?\s*)*(?:$MEMBER_MOD\s+)*([\w<>?\[\],.\s]+?)\s+(\w+)(?:\s*,\s*\w+)*(?:\s*=[^;]*)?\s*;\s*$"""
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
            // Only one package statement per compilation unit; keep the
            // first one so nested types still carry the right prefix.
            if (state.packageName.isEmpty()) state.packageName = m.groupValues[1]
            return
        }

        val topScope = state.scopeStack.lastOrNull()
        val insideMethodOrBlock = topScope == ScopeKind.METHOD_OR_BLOCK
        if (insideMethodOrBlock) return

        if (state.pendingScope == null) {
            TYPE_BEGIN.find(trimmed)?.let { m ->
                val kind = normalizeTypeKind(m.groupValues[1])
                val name = m.groupValues[2]
                val qname = buildQualifiedName(state.packageName, state.typeStack, name)
                state.typeStack.addLast(TypeBuilder(kind, name, qname, lineNo))
                state.pendingScope = ScopeKind.TYPE
                return
            }
        }

        val insideTypeBody = topScope == ScopeKind.TYPE
        if (!insideTypeBody || state.pendingScope != null) return

        val currentType = state.typeStack.lastOrNull() ?: return

        // Enum values: the first non-decl lines in an enum body list the
        // enum constants. Stop as soon as we see a `;` (which switches
        // enum bodies into "regular member" mode in Java).
        if (currentType.kind == "Enum" && !currentType.enumBodyDone) {
            // Strip everything that can trail an enum constant on the
            // same line: ctor args `(...)`, an `= expr` initialiser (not
            // valid Java but matched by other parsers), a comma to the
            // next constant, and the terminating `;` that switches the
            // enum body into "regular members" mode.
            val head = trimmed.substringBefore('(').substringBefore('=').substringBefore(',')
                .substringBefore(';').trim()
            if (head.isNotEmpty() && head.matches(Regex("\\w+")) &&
                head !in setOf("public","private","protected","static","final","abstract")) {
                currentType.members += MemberNode("EnumValue", head, head, lineNo)
                // A line can list several enum values separated by commas.
                val rest = trimmed.substringAfter(',', "")
                for (extra in rest.split(',')) {
                    val name = extra.substringBefore('(').substringBefore('=')
                        .substringBefore(';').trim()
                    if (name.isNotEmpty() && name.matches(Regex("\\w+"))) {
                        currentType.members += MemberNode("EnumValue", name, name, lineNo)
                    }
                }
                if (trimmed.contains(';')) currentType.enumBodyDone = true
                return
            }
            if (trimmed.contains(';')) currentType.enumBodyDone = true
        }

        matchMember(currentType, trimmed, lineNo)?.let { (node, opensBody) ->
            currentType.members += node
            if (opensBody) state.pendingScope = ScopeKind.METHOD_OR_BLOCK
        }
    }

    private fun matchMember(currentType: TypeBuilder, line: String, lineNo: Int): Pair<MemberNode, Boolean>? {
        METHOD_LIKE.find(line)?.let { m ->
            val returnType = m.groupValues[1].trim()
            val name = m.groupValues[2]
            val generics = m.groupValues[3].trim()
            val params = m.groupValues[4].trim()

            // A Java constructor has no return type and the same name as
            // the enclosing type. Everything else needs a return type.
            val kind = when {
                returnType.isEmpty() && name == currentType.name -> "Constructor"
                returnType.isEmpty() -> return@let null
                else -> "Method"
            }

            // Skip control-flow keywords that happen to fit the pattern
            // (e.g. `if (expr)` matches "name(params)").
            if (name in NON_METHOD_NAMES) return@let null

            val sig = buildString {
                append(name)
                if (generics.isNotEmpty()) append(generics)
                append('(').append(params).append(')')
                if (returnType.isNotEmpty() && kind == "Method") append(" : ").append(returnType)
            }.replace(Regex("\\s+"), " ")
            return MemberNode(kind, name, sig, lineNo) to true
        }

        FIELD.find(line)?.let { m ->
            val type = m.groupValues[1].trim()
            val name = m.groupValues[2]
            if (type in setOf("return","throw","new")) return@let null
            val sig = "$name : $type".replace(Regex("\\s+"), " ")
            return MemberNode("Field", name, sig, lineNo) to false
        }

        return null
    }

    private val NON_METHOD_NAMES = setOf(
        "if","for","while","switch","return","catch","synchronized","new","throw","super","this"
    )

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
                        // A `;` closes a pending method body opener for
                        // abstract / interface / native members.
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

        fun closeAllOpenTypes() {
            while (typeStack.isNotEmpty()) closeTopType()
        }
    }

    // ---- helpers ----------------------------------------------------------

    private fun normalizeTypeKind(raw: String): String = when (raw) {
        "class" -> "Class"
        "interface" -> "Interface"
        "enum" -> "Enum"
        "record" -> "Record"
        "@interface" -> "Annotation"
        else -> raw.replaceFirstChar { it.uppercaseChar() }
    }

    private fun buildQualifiedName(
        pkg: String,
        typeStack: ArrayDeque<TypeBuilder>,
        leaf: String
    ): String {
        val outer = typeStack.joinToString(".") { it.name }
        return listOf(pkg, outer, leaf).asSequence().filter { it.isNotEmpty() }.joinToString(".")
    }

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
            // Text block """..."""
            if (c == '"' && i + 2 < n && raw[i + 1] == '"' && raw[i + 2] == '"') {
                sb.append('"')
                i += 3
                while (i + 2 < n) {
                    if (raw[i] == '"' && raw[i + 1] == '"' && raw[i + 2] == '"') {
                        i += 3
                        break
                    }
                    if (raw[i] == '\\' && i + 1 < n) { i += 2; continue }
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
        var enumBodyDone = false
        fun build(): TypeNode =
            TypeNode(kind, name, qualifiedName, startLine, members.toList(), nested.toList())
    }
}
