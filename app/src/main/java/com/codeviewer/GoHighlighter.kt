package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * Go syntax colouriser, following the gopls / GoLand defaults:
 * blue keywords and predeclared types, brick strings (including
 * raw backtick strings), green comments, teal user types in
 * declaration / generic / struct-field positions, gold function
 * calls. Build-tag comments (`// +build ...` / `//go:build ...`)
 * fall out as regular line comments.
 */
object GoHighlighter : Highlighter {

    private val KEYWORDS = setOf(
        "break","case","chan","const","continue","default","defer","else","fallthrough","for","func","go",
        "goto","if","import","interface","map","package","range","return","select","struct","switch","type",
        "var"
    )

    private val PREDECLARED_TYPES = setOf(
        "bool","byte","complex64","complex128","error","float32","float64","int","int8","int16","int32",
        "int64","rune","string","uint","uint8","uint16","uint32","uint64","uintptr","any","comparable"
    )

    private val PREDECLARED_CONSTS = setOf("true", "false", "nil", "iota")

    private val NUMBER_RE = Regex(
        """\b(?:0[xX][0-9A-Fa-f_]+|0[bB][01_]+|0[oO][0-7_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?)i?\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    private val PASCAL_STATIC_TYPE = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)\.""")
    private val PASCAL_GENERIC_TYPE = Regex("""[\[<]\s*([A-Z][a-z][A-Za-z0-9_]*)""")

    // PascalCase in a declaration-like position: after `type`, `*`, `[]`,
    // `map[...]`, or in a field decl `Name Type`. Catches `type MyThing
    // struct`, `var x MyType`, `[]MyType`, `*MyType`.
    private val DECLARATION_TYPE = Regex(
        """(?<![.:\w])([A-Z][a-z][A-Za-z0-9_]*)(?=\s*[,>)\]}]|\s+[A-Za-z_])"""
    )

    private val MACRO = Regex("""\b([A-Z][A-Z0-9_]*[A-Z][A-Z0-9_]*)\b""")

    private val CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val NON_CALL_KEYWORDS = setOf(
        "if","for","switch","return","go","defer","range","chan","select","func"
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
                // Raw string literals: backtick-delimited, may span lines,
                // no escape processing.
                c == '`' -> {
                    val end = src.indexOf('`', i + 1).let { if (it < 0) n else it + 1 }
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
                word in KEYWORDS -> paint(out, start, m.range.last + 1, palette.keyword)
                word in PREDECLARED_TYPES -> paint(out, start, m.range.last + 1, palette.keyword)
                word in PREDECLARED_CONSTS -> paint(out, start, m.range.last + 1, palette.keyword)
            }
        }

        for (re in arrayOf(PASCAL_STATIC_TYPE, PASCAL_GENERIC_TYPE, DECLARATION_TYPE)) {
            for (m in re.findAll(src)) {
                val g = m.groups[1] ?: continue
                val start = g.range.first
                if (!safeToPaint(out, start, palette)) continue
                paint(out, start, g.range.last + 1, palette.type)
            }
        }

        for (m in MACRO.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.preproc)
        }

        for (m in CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val word = g.value
            if (word in NON_CALL_KEYWORDS || word in KEYWORDS ||
                word in PREDECLARED_TYPES || word in PREDECLARED_CONSTS) continue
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
