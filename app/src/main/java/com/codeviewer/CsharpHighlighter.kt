package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * Small C# syntax colorizer following VS' default token colouring:
 * blue keywords, brick strings, green comments, teal types,
 * muted preprocessor lines. Ships as a Highlighter so ViewerActivity
 * can pick it up per-file-extension.
 */
object CsharpHighlighter : Highlighter {

    private val KEYWORDS = setOf(
        "abstract","as","base","bool","break","byte","case","catch","char","checked","class","const",
        "continue","decimal","default","delegate","do","double","else","enum","event","explicit",
        "extern","false","finally","fixed","float","for","foreach","goto","if","implicit","in","int",
        "interface","internal","is","lock","long","namespace","new","null","object","operator","out",
        "override","params","private","protected","public","readonly","ref","return","sbyte","sealed",
        "short","sizeof","stackalloc","static","string","struct","switch","this","throw","true","try",
        "typeof","uint","ulong","unchecked","unsafe","ushort","using","virtual","void","volatile","while",
        // contextual / newer keywords
        "add","alias","async","await","dynamic","get","global","init","nameof","nint","notnull","nuint",
        "on","partial","record","remove","required","scoped","select","set","value","var","when","where",
        "with","yield","file","managed","unmanaged","or","and","not"
    )

    private val BUILT_IN_TYPES = setOf(
        "bool","byte","char","decimal","double","float","int","long","object","sbyte","short",
        "string","uint","ulong","ushort","void","dynamic","var","nint","nuint"
    )

    // Types that follow one of these keywords are painted as types
    // (VS colours them teal).
    private val TYPE_FOLLOWERS = Regex(
        """\b(new|is|as|typeof|nameof|out|in|ref|throw|catch|where|extends|implements|:)\s+([A-Z][\w.]*)"""
    )

    // Numbers: decimal, hex, binary, with suffixes.
    private val NUMBER_RE = Regex(
        """\b(?:0[xX][0-9A-Fa-f_]+|0[bB][01_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?)[uUlLfFdDmM]{0,2}\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    // PascalCase heuristic for framework / user type names. Requires at
    // least one lowercase letter in the first two characters, so acronym
    // constants like PROCESS_ALL_ACCESS, URL, IO and UPPER_SNAKE fields
    // stay uncoloured. Matches IntPtr, Encoding, Marshal, DllImport,
    // Process, Console, etc. Also catches PascalCase method names as
    // types, which over-colours slightly but is what VS Code / Sublime /
    // Notepad++ do for regex-based C# / VB highlighting.
    private val PASCAL_IDENT = Regex("""\b[A-Z][a-z][A-Za-z0-9_]*\b""")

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
                c == '"' -> {
                    val verbatim = i > 0 && src[i - 1] == '@'
                    var j = i + 1
                    while (j < n) {
                        val ch = src[j]
                        if (ch == '"') {
                            if (verbatim && j + 1 < n && src[j + 1] == '"') { j += 2; continue }
                            j++; break
                        }
                        if (!verbatim && ch == '\\' && j + 1 < n) { j += 2; continue }
                        if (!verbatim && ch == '\n') break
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
                c == '#' && isDirectiveStart(src, i) -> {
                    val end = src.indexOf('\n', i).let { if (it < 0) n else it }
                    paint(out, i, end, palette.preproc)
                    i = end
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
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.preproc)) continue
            val word = m.value
            when {
                word in BUILT_IN_TYPES -> paint(out, start, m.range.last + 1, palette.keyword)
                word in KEYWORDS -> paint(out, start, m.range.last + 1, palette.keyword)
            }
        }

        for (m in TYPE_FOLLOWERS.findAll(src)) {
            val g = m.groups[2] ?: continue
            if (isInSpan(out, g.range.first, palette.string) || isInSpan(out, g.range.first, palette.comment)) continue
            paint(out, g.range.first, g.range.last + 1, palette.type)
        }

        // Fallback: any PascalCase identifier not already a keyword,
        // string or comment gets the type colour. Catches framework
        // types like IntPtr, Encoding, Marshal, Console, DllImport.
        for (m in PASCAL_IDENT.findAll(src)) {
            val start = m.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.preproc) ||
                isInSpan(out, start, palette.keyword) ||
                isInSpan(out, start, palette.type)) continue
            paint(out, start, m.range.last + 1, palette.type)
        }

        return out
    }

    private fun isDirectiveStart(src: String, i: Int): Boolean {
        var k = i - 1
        while (k >= 0) {
            val ch = src[k]
            if (ch == '\n') return true
            if (!ch.isWhitespace()) return false
            k--
        }
        return true
    }

    private fun paint(sp: Spannable, start: Int, end: Int, color: Int) {
        if (start >= end) return
        sp.setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun isInSpan(sp: Spannable, at: Int, color: Int): Boolean {
        val spans = sp.getSpans(at, at + 1, ForegroundColorSpan::class.java)
        return spans.any { it.foregroundColor == color }
    }
}
