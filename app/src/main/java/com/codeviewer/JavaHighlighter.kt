package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * Java syntax colouriser, matching the VS / IntelliJ defaults:
 * blue keywords and primitive types, brick strings, green comments,
 * teal types, gold method calls. Annotations (`@Override`,
 * `@SuppressWarnings`) are painted teal with the leading `@` so they
 * read as a single unit.
 */
object JavaHighlighter : Highlighter {

    private val KEYWORDS = setOf(
        "abstract","assert","boolean","break","byte","case","catch","char","class","const","continue",
        "default","do","double","else","enum","extends","false","final","finally","float","for","goto",
        "if","implements","import","instanceof","int","interface","long","native","new","null","package",
        "private","protected","public","return","short","static","strictfp","super","switch","synchronized",
        "this","throw","throws","transient","true","try","void","volatile","while",
        // contextual / newer keywords
        "var","record","sealed","non-sealed","permits","yield"
    )

    private val BUILT_IN_TYPES = setOf(
        "boolean","byte","char","double","float","int","long","short","void","var"
    )

    private val TYPE_FOLLOWERS = Regex(
        """\b(new|instanceof|throws|extends|implements|catch)\s+([A-Z][\w.]*)"""
    )

    private val NUMBER_RE = Regex(
        """\b(?:0[xX][0-9A-Fa-f_]+|0[bB][01_]+|0[0-7_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?)[lLfFdD]?\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    // Static access and generic-arg PascalCase, same split as the C#
    // version: PascalCase word followed by `.` (so `Collections.sort`,
    // `Objects.requireNonNull`), or PascalCase word immediately after
    // `<` (generic arg, as in `List<Foo>`). The lookbehind on the
    // static form keeps `obj.Prop.whatever` from painting `Prop`.
    private val PASCAL_STATIC_TYPE = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)\.""")
    private val PASCAL_GENERIC_TYPE = Regex("""<\s*([A-Z][a-z][A-Za-z0-9_]*)""")

    // PascalCase in a declaration-like position: followed by whitespace
    // and another identifier (`MyClass obj`), `>` (end of generic),
    // `,` (next generic arg), or `[` (array type). Doesn't fire on
    // `MyClass.foo` (static, above), `MyClass(` (constructor call,
    // handled below), or `MyClass;` (statement reference).
    private val DECLARATION_TYPE = Regex(
        """(?<![.:\w])([A-Z][a-z][A-Za-z0-9_]*)(?=\s*[,>\[]|\s+[A-Za-z_])"""
    )

    // Annotation name: `@Override`, `@SuppressWarnings`, `@Foo.Bar`.
    // Captures the whole `@Name` including the `@` so we paint both.
    private val ANNOTATION = Regex("""@([A-Za-z_][\w.]*)""")

    // UPPER_SNAKE constants, same filter as the C# version.
    private val MACRO = Regex("""\b([A-Z][A-Z0-9_]*[A-Z][A-Z0-9_]*)\b""")

    // Constructor-looking call: a PascalCase name immediately before `(`,
    // not preceded by `.` or another word char. Catches constructor
    // declarations `StreamConnector( InputStream wz, ... )` and bare
    // constructor calls (`new` was already handled by TYPE_FOLLOWERS)
    // so they read as a type rather than a function call.
    private val CTOR_CALL = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)\s*\(""")

    private val CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val NON_CALL_KEYWORDS = setOf(
        "if","for","while","switch","return","throw","catch","new","instanceof","synchronized",
        "assert","yield","super","this"
    )

    override fun highlight(text: CharSequence, palette: Palette): Spannable {
        val out = SpannableString(text)
        val src = text.toString()
        val n = src.length

        var i = 0
        var inBlockComment = false
        while (i < n) {
            if (inBlockComment) {
                val end = src.indexOf("*/", i).let { if (it < 0) n else it + 2 }
                paint(out, i, end, palette.comment)
                inBlockComment = end == n
                i = end
                continue
            }
            val c = src[i]
            when {
                c == '/' && i + 1 < n && src[i + 1] == '/' -> {
                    val end = src.indexOf('\n', i).let { if (it < 0) n else it }
                    paint(out, i, end, palette.comment)
                    i = end
                }
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    val end = src.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    paint(out, i, end, palette.comment)
                    inBlockComment = end == n
                    i = end
                }
                // Java 15+ text block: """..."""
                c == '"' && i + 2 < n && src[i + 1] == '"' && src[i + 2] == '"' -> {
                    val end = src.indexOf("\"\"\"", i + 3).let { if (it < 0) n else it + 3 }
                    paint(out, i, end, palette.string)
                    i = end
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < n) {
                        val ch = src[j]
                        if (ch == '"') { j++; break }
                        if (ch == '\\' && j + 1 < n) { j += 2; continue }
                        if (ch == '\n') break
                        j++
                    }
                    paint(out, i, j, palette.string)
                    i = j
                }
                c == '\'' -> {
                    var j = i + 1
                    while (j < n) {
                        val ch = src[j]
                        if (ch == '\\' && j + 1 < n) { j += 2; continue }
                        if (ch == '\'') { j++; break }
                        if (ch == '\n') break
                        j++
                    }
                    paint(out, i, j, palette.string)
                    i = j
                }
                else -> i++
            }
        }

        for (m in NUMBER_RE.findAll(src)) {
            val s = m.range.first
            if (isInSpan(out, s, palette.string) || isInSpan(out, s, palette.comment)) continue
            paint(out, s, m.range.last + 1, palette.number)
        }

        for (m in WORD_RE.findAll(src)) {
            val start = m.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment)) continue
            val word = m.value
            when {
                word in BUILT_IN_TYPES -> paint(out, start, m.range.last + 1, palette.keyword)
                word in KEYWORDS -> paint(out, start, m.range.last + 1, palette.keyword)
            }
        }

        for (m in TYPE_FOLLOWERS.findAll(src)) {
            val g = m.groups[2] ?: continue
            if (!safeToPaint(out, g.range.first, palette)) continue
            paint(out, g.range.first, g.range.last + 1, palette.type)
        }

        for (re in arrayOf(PASCAL_STATIC_TYPE, PASCAL_GENERIC_TYPE, DECLARATION_TYPE)) {
            for (m in re.findAll(src)) {
                val g = m.groups[1] ?: continue
                val start = g.range.first
                if (!safeToPaint(out, start, palette)) continue
                paint(out, start, g.range.last + 1, palette.type)
            }
        }

        // Annotations: paint the leading `@` plus the name as type-coloured.
        for (m in ANNOTATION.findAll(src)) {
            val start = m.range.first
            if (isInSpan(out, start, palette.string) || isInSpan(out, start, palette.comment)) continue
            paint(out, start, m.range.last + 1, palette.type)
        }

        for (m in MACRO.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.preproc)
        }

        // Before the function-call pass, promote `Foo(...)` to a type
        // colour so constructor declarations and bare constructor calls
        // read as types.
        for (m in CTOR_CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.type)
        }

        for (m in CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val word = g.value
            if (word in NON_CALL_KEYWORDS || word in KEYWORDS || word in BUILT_IN_TYPES) continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.function)
        }

        return out
    }

    private fun safeToPaint(out: Spannable, at: Int, palette: Palette): Boolean =
        !isInSpan(out, at, palette.string) &&
        !isInSpan(out, at, palette.comment) &&
        !isInSpan(out, at, palette.keyword) &&
        !isInSpan(out, at, palette.type) &&
        !isInSpan(out, at, palette.number)

    private fun paint(sp: Spannable, start: Int, end: Int, color: Int) {
        if (start >= end) return
        sp.setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun isInSpan(sp: Spannable, at: Int, color: Int): Boolean {
        val spans = sp.getSpans(at, at + 1, ForegroundColorSpan::class.java)
        return spans.any { it.foregroundColor == color }
    }
}
