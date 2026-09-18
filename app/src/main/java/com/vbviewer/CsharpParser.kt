package com.vbviewer

/**
 * Structural parser for C# source, aimed at driving the two navigation
 * dropdowns Visual Studio shows: types on the left (Class / Struct /
 * Interface / Enum / Record), members on the right (Method / Property /
 * Field / Event / Constructor / Destructor / EnumValue).
 *
 * Regex + brace-depth based, like VbParser. C# is brace-delimited rather
 * than line-oriented, so scopes are tracked by counting `{` and `}`
 * (respecting strings and comments); a member is captured only when the
 * enclosing scope is a TYPE body, not a method body or a plain block.
 */
object CsharpParser : CodeParser {

    private enum class ScopeKind { NAMESPACE, TYPE, METHOD_OR_BLOCK }

    private val NAMESPACE_FILE = Regex("""^\s*namespace\s+([\w.]+)\s*;\s*$""")
    private val NAMESPACE_BLOCK = Regex("""^\s*namespace\s+([\w.]+)\b""")

    private const val TYPE_MOD =
        "(?:public|private|protected|internal|static|abstract|sealed|partial|new|unsafe|readonly|ref|file)"
    private val TYPE_BEGIN = Regex(
        """^\s*(?:\[[^]]*]\s*)*(?:$TYPE_MOD\s+)*(class|struct|interface|enum|record\s+class|record\s+struct|record)\s+(\w+)(?:\s*<[^>]+>)?"""
    )

    private const val MEMBER_MOD =
        "(?:public|private|protected|internal|static|virtual|override|abstract|async|extern|new|sealed|unsafe|readonly|partial|volatile|const|explicit|implicit|required|file)"

    // The line just has to lead with attrs, mods, an optional return type,
    // a name, optional generics, and an argument list in parens. Anything
    // after the closing paren - a where clause, a colon-base initialiser,
    // an expression-bodied arrow, a same-line block, or nothing when the
    // opening brace lives on the next line - is left for consumeBraces to
    // sort out. Not anchoring to end of line is what makes same-line
    // constructor bodies work.
    private val METHOD_LIKE = Regex(
        """^\s*(?:\[[^]]*]\s*)*(?:$MEMBER_MOD\s+)*(?:(~)?([\w<>?\[\],.\s]+?)\s+)?(\w+)\s*(<[^>]+>)?\s*\(([^)]*)\)"""
    )

    private val PROPERTY = Regex(
        """^\s*(?:\[[^]]*]\s*)*(?:$MEMBER_MOD\s+)*([\w<>?\[\],.\s]+?)\s+(this\s*\[[^]]*]|\w+)\s*(?:\{|=>)"""
    )

    private val FIELD = Regex(
        """^\s*(?:\[[^]]*]\s*)*(?:$MEMBER_MOD\s+)*([\w<>?\[\],.\s]+?)\s+(\w+)(?:\s*,\s*\w+)*(?:\s*=[^;]*)?\s*;\s*$"""
    )

    private val EVENT = Regex(
        """^\s*(?:\[[^]]*]\s*)*(?:$MEMBER_MOD\s+)*event\s+([\w<>?\[\],.\s]+?)\s+(\w+)\s*[{;=]"""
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

        // Close any unclosed types (unbalanced source).
        state.closeAllOpenTypes()

        // Flatten nested types so every type appears in the dropdown.
        val flat = mutableListOf<TypeNode>()
        fun walk(t: TypeNode) {
            flat += t
            for (n in t.nestedTypes) walk(n)
        }
        for (t in state.topTypes) walk(t)

        return ParseResult(flat.toList(), state.fileLevel.toList())
    }

    private fun classifyLine(state: ParseState, trimmed: String, lineNo: Int) {
        // File-scoped namespace: `namespace Foo.Bar;` (C# 10+)
        NAMESPACE_FILE.matchEntire(trimmed)?.let { m ->
            state.namespaceStack.addLast(m.groupValues[1])
            return
        }

        val topScope = state.scopeStack.lastOrNull()
        val insideMethodOrBlock = topScope == ScopeKind.METHOD_OR_BLOCK
        if (insideMethodOrBlock) return

        if (state.pendingScope == null) {
            NAMESPACE_BLOCK.find(trimmed)?.let { m ->
                state.namespaceStack.addLast(m.groupValues[1])
                state.pendingScope = ScopeKind.NAMESPACE
                return
            }
        }

        if (state.pendingScope == null) {
            TYPE_BEGIN.find(trimmed)?.let { m ->
                val kind = normalizeTypeKind(m.groupValues[1].replace(Regex("\\s+"), " "))
                val name = m.groupValues[2]
                val qname = buildQualifiedName(state.namespaceStack, state.typeStack, name)
                state.typeStack.addLast(TypeBuilder(kind, name, qname, lineNo))
                state.pendingScope = ScopeKind.TYPE
                return
            }
        }

        val insideTypeBody = topScope == ScopeKind.TYPE
        if (!insideTypeBody || state.pendingScope != null) return

        val currentType = state.typeStack.lastOrNull() ?: return

        // Enum values: any non-decl line inside an enum body is a value.
        if (currentType.kind == "Enum") {
            val valueName = trimmed.substringBefore('=').substringBefore(',').trim()
            if (valueName.isNotEmpty() && valueName.matches(Regex("\\w+"))) {
                currentType.members += MemberNode("EnumValue", valueName, valueName, lineNo)
            }
            return
        }

        matchMember(currentType, trimmed, lineNo)?.let { (node, opensBody) ->
            currentType.members += node
            if (opensBody) state.pendingScope = ScopeKind.METHOD_OR_BLOCK
        }
    }

    private fun matchMember(currentType: TypeBuilder, line: String, lineNo: Int): Pair<MemberNode, Boolean>? {
        // Event first (`event Foo Bar` also fits the property shape).
        EVENT.find(line)?.let { m ->
            val type = m.groupValues[1].trim()
            val name = m.groupValues[2]
            val sig = "$name : $type".replace(Regex("\\s+"), " ")
            val opensBody = line.contains('{')
            return MemberNode("Event", name, sig, lineNo) to opensBody
        }

        // Method / constructor / destructor.
        METHOD_LIKE.find(line)?.let { m ->
            val destructor = m.groupValues[1] == "~"
            val returnType = m.groupValues[2].trim()
            val name = m.groupValues[3]
            val generics = m.groupValues[4].trim()
            val params = m.groupValues[5].trim()

            val kind = when {
                destructor -> "Destructor"
                returnType.isEmpty() && name == currentType.name -> "Constructor"
                returnType.isEmpty() -> return@let null
                else -> "Method"
            }

            val nameLabel = if (destructor) "~$name" else name
            val sig = buildString {
                append(nameLabel)
                if (generics.isNotEmpty()) append(generics)
                append('(').append(params).append(')')
                if (returnType.isNotEmpty() && kind == "Method") append(" : ").append(returnType)
            }.replace(Regex("\\s+"), " ")
            // Always mark a method body as pending; a same-line ';' or
            // '=> expr;' (bodyless / expression-bodied) will clear it in
            // consumeBraces before any `{` is opened.
            return MemberNode(kind, nameLabel, sig, lineNo) to true
        }

        PROPERTY.find(line)?.let { m ->
            val type = m.groupValues[1].trim()
            val nameRaw = m.groupValues[2].trim()
            val isIndexer = nameRaw.startsWith("this")
            val name = if (isIndexer) "this[]" else nameRaw
            val sig = "$name : $type".replace(Regex("\\s+"), " ")
            // Full property bodies are opened by a `{`; auto-property
            // `{ get; set; }` on the same line also opens and closes its
            // own scope via consumeBraces. Either way we do NOT flag this
            // line as opening a method body - the body is a property body,
            // not a method body, and its inner statements are trivial.
            return MemberNode(if (isIndexer) "Indexer" else "Property", name, sig, lineNo) to false
        }

        FIELD.find(line)?.let { m ->
            val type = m.groupValues[1].trim()
            val name = m.groupValues[2]
            val sig = "$name : $type".replace(Regex("\\s+"), " ")
            return MemberNode("Field", name, sig, lineNo) to false
        }

        return null
    }

    // ---- state ------------------------------------------------------------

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
                        val closed = scopeStack.removeLastOrNull()
                        when (closed) {
                            ScopeKind.TYPE -> closeTopType()
                            ScopeKind.NAMESPACE -> {
                                if (namespaceStack.isNotEmpty()) namespaceStack.removeLast()
                            }
                            else -> { /* METHOD_OR_BLOCK or null */ }
                        }
                    }
                    ';' -> {
                        // A `;` terminates whatever declaration was pending
                        // its body opener on this line. For a type, that's
                        // a record with primary constructor and no body:
                        // `public record Foo(int X);`. For a method / block,
                        // it's an interface member, an abstract member, or
                        // an expression-bodied member - all bodyless.
                        when (pendingScope) {
                            ScopeKind.TYPE -> { closeTopType(); pendingScope = null }
                            ScopeKind.METHOD_OR_BLOCK -> pendingScope = null
                            else -> { /* nothing */ }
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

    // ---- helpers ----------------------------------------------------------

    private fun normalizeTypeKind(raw: String): String = when (raw.lowercase()) {
        "class" -> "Class"
        "struct" -> "Struct"
        "interface" -> "Interface"
        "enum" -> "Enum"
        "record", "record class" -> "Record"
        "record struct" -> "RecordStruct"
        else -> raw.replaceFirstChar { it.uppercaseChar() }
    }

    private fun buildQualifiedName(
        namespaces: ArrayDeque<String>,
        typeStack: ArrayDeque<TypeBuilder>,
        leaf: String
    ): String {
        val ns = namespaces.joinToString(".")
        val outer = typeStack.joinToString(".") { it.name }
        return listOf(ns, outer, leaf).filter { it.isNotEmpty() }.joinToString(".")
    }

    // ---- string / comment stripping ---------------------------------------

    private data class StrippedLine(val text: String, val endsInBlockComment: Boolean)

    /**
     * Removes contents of strings, character literals, line comments
     * (//...) and multi-line block comments (slash-star ... star-slash)
     * from a single line, keeping the quote / marker characters as
     * placeholders so brace counts still balance and regex anchors still
     * line up.
     *
     * `startInBlockComment` carries the block-comment state from the
     * previous line.
     */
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
            if (c == '"') {
                val verbatim = i > 0 && raw[i - 1] == '@'
                sb.append('"')
                i++
                while (i < n) {
                    val ch = raw[i]
                    if (ch == '"') {
                        if (verbatim && i + 1 < n && raw[i + 1] == '"') { i += 2; continue }
                        i++; break
                    }
                    if (!verbatim && ch == '\\' && i + 1 < n) { i += 2; continue }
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
