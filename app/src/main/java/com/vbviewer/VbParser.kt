package com.vbviewer

/**
 * Lightweight structural parser for Visual Basic .NET source, aimed at
 * building the two navigation dropdowns Visual Studio shows above the
 * editor: types (Class / Module / Structure / Interface / Enum) on the
 * left, and their members (Sub / Function / Property / Event / Field /
 * Enum value / Declare / Operator) on the right.
 *
 * The parser is intentionally regex/line based. VB source is line
 * oriented and the constructs we care about all start at the beginning of
 * a (trimmed) line, so this handles real-world files well enough for
 * navigation without pulling in a full grammar.
 */
object VbParser {

    class TypeNode(
        val kind: String,               // "Class", "Module", "Structure", "Interface", "Enum"
        val name: String,
        val qualifiedName: String,      // includes namespace + nesting
        val line: Int,                  // 0-based line index of declaration
        val members: List<MemberNode>,
        val nestedTypes: List<TypeNode>
    )

    data class MemberNode(
        val kind: String,               // "Sub", "Function", "Property", "Event", "Field", "Declare", "Operator", "EnumValue", "Constructor"
        val name: String,
        val signature: String,          // pretty label shown in the dropdown
        val line: Int
    )

    data class ParseResult(
        val types: List<TypeNode>,
        /**
         * A synthetic "(File level)" bucket that gathers members declared
         * outside any type - typical in Modules-less script files or in
         * top-level VB scripts. Empty for most real files.
         */
        val fileLevel: List<MemberNode>
    )

    // ---- regexes ----------------------------------------------------------

    private val COMMENT_LINE = Regex("""^\s*(?:'|REM\b).*$""", RegexOption.IGNORE_CASE)

    private val NAMESPACE_BEGIN = Regex(
        """^\s*Namespace\s+([\w.]+)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val NAMESPACE_END = Regex("""^\s*End\s+Namespace\b""", RegexOption.IGNORE_CASE)

    // Class / Module / Structure / Interface / Enum
    private val TYPE_BEGIN = Regex(
        """^\s*(?:(?:Public|Private|Friend|Protected|Protected\s+Friend|Friend\s+Protected|Shared|Partial|MustInherit|NotInheritable|Static)\s+)*(Class|Module|Structure|Interface|Enum)\s+(\w+)(?:\s*\(\s*Of\b[^)]*\))?""",
        RegexOption.IGNORE_CASE
    )

    // Sub / Function / Property with an optional signature. The params group
    // is greedy so a nested pair such as IEnumerable of T inside the arg list
    // resolves to the outer closing paren. An optional trailing "= expr"
    // handles auto-property initialisers like `As String = String.Empty`.
    private val MEMBER_METHOD_LIKE = Regex(
        """^\s*(?:(?:Public|Private|Friend|Protected|Protected\s+Friend|Friend\s+Protected|Shared|Overrides|Overridable|Overloads|Async|Iterator|MustOverride|NotOverridable|Shadows|Default|ReadOnly|WriteOnly|Partial|Static)\s+)*(Sub|Function|Property|Operator)\s+(\w+|New)(\s*\(.*\))?(?:\s+As\s+([\w.(),\s]+?))?(?:\s*=.*)?\s*(?:'.*)?$""",
        RegexOption.IGNORE_CASE
    )

    // Event MyEvent(ByVal ...) / Event MyEvent As EventHandler
    private val MEMBER_EVENT = Regex(
        """^\s*(?:(?:Public|Private|Friend|Protected|Protected\s+Friend|Friend\s+Protected|Shared|Shadows|Custom)\s+)*Event\s+(\w+)(\s*\(.*\))?(?:\s+As\s+([\w.]+))?""",
        RegexOption.IGNORE_CASE
    )

    // Declare Sub/Function Foo Lib "..." (...)
    private val MEMBER_DECLARE = Regex(
        """^\s*(?:(?:Public|Private|Friend|Protected)\s+)*Declare\s+(?:Ansi\s+|Unicode\s+|Auto\s+)?(Sub|Function)\s+(\w+)\s+Lib\s+"[^"]*"(?:\s+Alias\s+"[^"]*")?(\s*\(.*\))?""",
        RegexOption.IGNORE_CASE
    )

    // Dim / Const / Private Foo As Bar - field-ish declarations at type scope.
    // At least one leading modifier is required, so plain body statements are
    // not swept up. Const and Dim work as either modifier or opener.
    private const val FIELD_MODIFIER =
        "(?:Public|Private|Friend|Protected|Protected\\s+Friend|Friend\\s+Protected|Shared|ReadOnly|Shadows|WithEvents|Static|Dim|Const)"
    private val MEMBER_FIELD = Regex(
        """^\s*(?:$FIELD_MODIFIER\s+)+(\w+)(?:\s*,\s*\w+)*(?:\s+As\s+([\w.(),\s]+?))?(?:\s*=.*)?$""",
        RegexOption.IGNORE_CASE
    )

    // Block-ending tokens we track so we can tell when a Sub/Function ends
    // and when to close the current type. Includes Get/Set/AddHandler/
    // RemoveHandler/RaiseEvent so full properties and custom events
    // release their body-depth cleanly. The `\s*$` tail is important:
    // multi-line lambdas passed as arguments (`Func(Function(x) ...
    // End Function)`) also carry an `End Function`, but not at end of
    // line - anchoring to $ keeps lambda closers from decrementing
    // methodDepth in the middle of the real enclosing method.
    private val BLOCK_END = Regex(
        """^\s*End\s+(Sub|Function|Property|Operator|Event|Get|Set|AddHandler|RemoveHandler|RaiseEvent|Class|Module|Structure|Interface|Enum|Namespace)\s*$""",
        RegexOption.IGNORE_CASE
    )

    // A Get/Set/AddHandler/RemoveHandler/RaiseEvent line opens a body inside
    // a full Property or Custom Event; we track those so Dim statements
    // inside them are not mis-classified as fields.
    private val ACCESSOR_BEGIN = Regex(
        """^\s*(?:(?:Public|Private|Friend|Protected|Protected\s+Friend|Friend\s+Protected)\s+)?(Get|Set|AddHandler|RemoveHandler|RaiseEvent)\b(?:\s*\(.*\))?\s*$""",
        RegexOption.IGNORE_CASE
    )

    // ---- entry point ------------------------------------------------------

    fun parse(source: String): ParseResult {
        val physical = source.split('\n')
        val logical = joinContinuations(physical)

        val namespaceStack = ArrayDeque<String>()
        val typeStack = ArrayDeque<TypeBuilder>()
        val topTypes = mutableListOf<TypeNode>()
        val fileLevel = mutableListOf<MemberNode>()

        // Track "inside a method body" so we don't pick up local Dims as
        // fields, or an inner Sub inside a Function.
        var methodDepth = 0

        for ((i, joined) in logical) {
            val line = stripInlineComment(joined)
            if (line.isBlank() || COMMENT_LINE.containsMatchIn(joined)) continue

            val nsBegin = NAMESPACE_BEGIN.find(line)
            if (nsBegin != null) {
                namespaceStack.addLast(nsBegin.groupValues[1])
                continue
            }
            if (NAMESPACE_END.containsMatchIn(line)) {
                if (namespaceStack.isNotEmpty()) namespaceStack.removeLast()
                continue
            }

            val blockEnd = BLOCK_END.find(line)
            if (blockEnd != null) {
                val what = blockEnd.groupValues[1].lowercase()
                when (what) {
                    "sub", "function", "operator",
                    "get", "set", "addhandler", "removehandler", "raiseevent" -> {
                        if (methodDepth > 0) methodDepth--
                    }
                    "property", "event" -> {
                        // Property / Event containers do not carry their own
                        // methodDepth (only their accessors do), so nothing
                        // to decrement here.
                    }
                    "class", "module", "structure", "interface", "enum" -> {
                        val closed = typeStack.removeLastOrNull()
                        if (closed != null) {
                            val node = closed.build()
                            val parent = typeStack.lastOrNull()
                            if (parent != null) parent.nested += node else topTypes += node
                        }
                    }
                }
                continue
            }

            // A Get / Set / AddHandler / etc. body inside a Property or
            // Custom Event bumps methodDepth so Dim statements inside are
            // treated as locals, not fields.
            if (ACCESSOR_BEGIN.containsMatchIn(line)) {
                methodDepth++
                continue
            }

            val typeBegin = if (methodDepth == 0) TYPE_BEGIN.find(line) else null
            if (typeBegin != null) {
                val kind = normalizeKind(typeBegin.groupValues[1])
                val name = typeBegin.groupValues[2]
                val qualified = buildQualifiedName(namespaceStack, typeStack, name)
                typeStack.addLast(TypeBuilder(kind, name, qualified, i))
                continue
            }

            val currentType = typeStack.lastOrNull()

            if (currentType?.kind == "Enum" && methodDepth == 0) {
                val head = line.trim().substringBefore('=').substringBefore(' ').trim()
                val enumName = head.trim('[', ']')
                if (enumName.isNotEmpty() && enumName.matches(Regex("\\w+"))) {
                    currentType.members += MemberNode("EnumValue", enumName, enumName, i)
                }
                continue
            }

            if (methodDepth != 0) continue

            val method = MEMBER_METHOD_LIKE.find(line)
            if (method != null) {
                val kind = normalizeKind(method.groupValues[1])
                val rawName = method.groupValues[2]
                val params = method.groupValues[3].trim()
                val ret = method.groupValues[4].trim()
                val displayKind = if (rawName.equals("New", ignoreCase = true)) "Constructor" else kind
                val sig = buildString {
                    append(rawName)
                    if (params.isNotEmpty()) append(params)
                    if (ret.isNotEmpty()) append(" As ").append(ret)
                }.replace(Regex("\\s+"), " ")
                val node = MemberNode(displayKind, rawName, sig, i)
                if (currentType != null) currentType.members += node else fileLevel += node
                val isAbstract = line.contains(Regex("""\bMustOverride\b""", RegexOption.IGNORE_CASE))
                val inInterface = currentType?.kind == "Interface"
                // Property containers hold accessors, not statements - the
                // Get/Set body opens its own depth via ACCESSOR_BEGIN, so
                // Property itself does not increment methodDepth. That way
                // auto-properties (which have no End Property) do not
                // leave the depth counter stuck open.
                val opensBody = !inInterface && !isAbstract && kind != "Property"
                if (opensBody) methodDepth++
                continue
            }

            val event = MEMBER_EVENT.find(line)
            if (event != null) {
                val name = event.groupValues[1]
                val paramsPart = event.groupValues[2].trim()
                val sig = if (paramsPart.isNotEmpty()) name + paramsPart else name
                val node = MemberNode("Event", name, sig, i)
                if (currentType != null) currentType.members += node else fileLevel += node
                continue
            }

            val declare = MEMBER_DECLARE.find(line)
            if (declare != null) {
                val kind = normalizeKind(declare.groupValues[1])
                val name = declare.groupValues[2]
                val params = declare.groupValues[3].trim()
                val node = MemberNode(kind, name, name + params, i)
                if (currentType != null) currentType.members += node else fileLevel += node
                continue
            }

            if (currentType != null) {
                val field = MEMBER_FIELD.find(line)
                if (field != null) {
                    val name = field.groupValues[1]
                    val ret = field.groupValues[2].trim()
                    val sig = if (ret.isNotEmpty()) "$name As $ret" else name
                    currentType.members += MemberNode("Field", name, sig, i)
                }
            }
        }

        // Close any unterminated types so the outline still shows.
        while (typeStack.isNotEmpty()) {
            val closed = typeStack.removeLast()
            val node = closed.build()
            val parent = typeStack.lastOrNull()
            if (parent != null) parent.nested += node else topTypes += node
        }

        // Flatten nested types so the dropdown lists every type in the file.
        val flat = mutableListOf<TypeNode>()
        fun walk(t: TypeNode) {
            flat += t
            for (n in t.nestedTypes) walk(n)
        }
        for (t in topTypes) walk(t)

        return ParseResult(flat.toList(), fileLevel.toList())
    }

    // ---- helpers ----------------------------------------------------------

    private fun normalizeKind(raw: String): String {
        val lower = raw.lowercase()
        return lower.replaceFirstChar { it.uppercaseChar() }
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

    /**
     * Fold VB's ` _` line-continuation into a single logical line while
     * remembering the original starting index, so navigation still jumps
     * to the physical line where the declaration begins.
     *
     * A continuation is a line whose last non-comment, non-whitespace
     * character is `_`, preceded by whitespace (or the start of line).
     */
    private fun joinContinuations(physical: List<String>): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        var i = 0
        while (i < physical.size) {
            val startIdx = i
            val sb = StringBuilder(physical[i])
            while (endsWithLineContinuation(sb)) {
                trimTrailingContinuation(sb)
                i++
                if (i >= physical.size) break
                sb.append(' ').append(physical[i])
            }
            out += startIdx to sb.toString()
            i++
        }
        return out
    }

    private fun endsWithLineContinuation(sb: CharSequence): Boolean {
        val stripped = stripInlineComment(sb.toString()).trimEnd()
        if (stripped.isEmpty()) return false
        // Explicit VB continuation: trailing " _"
        val last = stripped.last()
        if (last == '_' && (stripped.length == 1 || stripped[stripped.length - 2].isWhitespace())) {
            return true
        }
        // Implicit continuation (VB.NET 2010+): a paren / bracket / brace
        // opened on the accumulated line has not been closed yet, so
        // whatever comes next is still part of the same statement. This
        // also naturally handles the "close-bracket-on-next-line" case
        // that a trailing-char check would miss (e.g. `= 0<newline>)`).
        return netBracketBalance(stripped) > 0
    }

    /**
     * Count unmatched `(`, `[`, `{` on the given text. Characters inside
     * a double-quoted string do not count.
     */
    private fun netBracketBalance(text: String): Int {
        var balance = 0
        var inStr = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' -> {
                    // Doubled quotes are an escaped quote inside a string.
                    if (inStr && i + 1 < text.length && text[i + 1] == '"') { i++ }
                    else inStr = !inStr
                }
                !inStr -> when (c) {
                    '(', '{', '[' -> balance++
                    ')', '}', ']' -> balance--
                }
            }
            i++
        }
        return balance
    }

    private fun trimTrailingContinuation(sb: StringBuilder) {
        val stripped = stripInlineComment(sb.toString()).trimEnd()
        // Drop only the explicit '_' marker; implicit continuators (',', '(',
        // '{', '[') are part of the statement and must be preserved so the
        // joined text is still valid VB.
        val cut = if (stripped.endsWith('_')) stripped.dropLast(1).trimEnd() else stripped
        sb.setLength(0)
        sb.append(cut)
    }

    private fun stripInlineComment(raw: String): String {
        // Cheap comment stripper that respects "..." strings.
        val sb = StringBuilder(raw.length)
        var inStr = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '"') {
                inStr = !inStr
                sb.append(c)
            } else if (!inStr && c == '\'') {
                break
            } else {
                sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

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
