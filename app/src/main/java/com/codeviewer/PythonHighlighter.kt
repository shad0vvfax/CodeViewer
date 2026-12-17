package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * Python syntax colouriser, following the PyCharm / VS Code defaults:
 * blue keywords, brick strings (single, double and triple-quoted,
 * including `r"..."`, `b"..."`, `f"..."` prefixes), green `#`
 * comments, teal built-in types and classes, gold function / method
 * calls, decorators (`@foo.bar`) painted teal with the leading `@`.
 */
object PythonHighlighter : Highlighter {

    private val KEYWORDS = setOf(
        "False","None","True","and","as","assert","async","await","break","class","continue","def","del",
        "elif","else","except","finally","for","from","global","if","import","in","is","lambda","nonlocal",
        "not","or","pass","raise","return","try","while","with","yield","match","case"
    )

    // Common built-in types + classes PyCharm paints teal.
    private val BUILTINS = setOf(
        "bool","bytearray","bytes","complex","dict","float","frozenset","int","list","memoryview","object",
        "range","set","str","tuple","type","Exception","BaseException","ValueError","TypeError","KeyError",
        "IndexError","RuntimeError","StopIteration","FileNotFoundError","NotImplementedError",
        "ArithmeticError","AttributeError","ImportError","OSError","Any","None"
    )

    // Built-in functions - painted like keywords (same as PyCharm).
    private val BUILTIN_FUNCTIONS = setOf(
        "abs","all","any","ascii","bin","callable","chr","classmethod","compile","delattr","dir","divmod",
        "enumerate","eval","exec","filter","format","getattr","globals","hasattr","hash","help","hex","id",
        "input","isinstance","issubclass","iter","len","locals","map","max","min","next","oct","open","ord",
        "pow","print","property","repr","reversed","round","setattr","slice","sorted","staticmethod","sum",
        "super","vars","zip","__import__"
    )

    private val NUMBER_RE = Regex(
        """\b(?:0[xX][0-9A-Fa-f_]+|0[bB][01_]+|0[oO][0-7_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?)[jJ]?\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    private val PASCAL_TYPE = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)""")
    private val UPPER_SNAKE = Regex("""\b([A-Z][A-Z0-9_]*[A-Z][A-Z0-9_]*)\b""")

    // Decorator: `@identifier(.identifier)*`, optionally followed by args.
    private val DECORATOR = Regex("""(?m)^\s*@([A-Za-z_][\w.]*)""")

    private val CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val NON_CALL_KEYWORDS = setOf(
        "if","for","while","return","yield","raise","not","and","or","in","is","lambda","class","def",
        "with","assert","elif","else","try","except","finally","from","import","as","global","nonlocal",
        "match","case"
    )

    override fun highlight(text: CharSequence, palette: Palette): Spannable {
        val out = SpannableString(text)
        val src = text.toString()
        val n = src.length

        var i = 0
        while (i < n) {
            val c = src[i]
            when {
                c == '#' -> {
                    val end = src.indexOf('\n', i).let { if (it < 0) n else it }
                    paint(out, i, end, palette.comment)
                    i = end
                }
                isStringStart(src, i) -> {
                    i = paintPythonString(out, src, i, palette)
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
                word in BUILTIN_FUNCTIONS -> paint(out, start, m.range.last + 1, palette.keyword)
                word in BUILTINS -> paint(out, start, m.range.last + 1, palette.type)
            }
        }

        for (m in PASCAL_TYPE.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.type)
        }

        for (m in UPPER_SNAKE.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.preproc)
        }

        for (m in DECORATOR.findAll(src)) {
            val start = m.range.first + m.value.indexOf('@')
            if (isInSpan(out, start, palette.string) || isInSpan(out, start, palette.comment)) continue
            paint(out, start, m.range.last + 1, palette.type)
        }

        for (m in CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val word = g.value
            if (word in NON_CALL_KEYWORDS || word in KEYWORDS) continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.function)
        }

        return out
    }

    /**
     * Returns true if position `i` in `src` begins a Python string
     * literal, taking the optional `r` / `b` / `u` / `f` prefix (and
     * common combinations like `rb` / `fr`) into account.
     */
    private fun isStringStart(src: String, i: Int): Boolean {
        if (i >= src.length) return false
        val ch = src[i]
        if (ch == '"' || ch == '\'') return true
        if (!"rRbBuUfF".contains(ch)) return false
        var k = i + 1
        if (k < src.length && "rRbBuUfF".contains(src[k]) && src[k].lowercaseChar() != ch.lowercaseChar()) {
            k++
        }
        return k < src.length && (src[k] == '"' || src[k] == '\'')
    }

    /**
     * Paint a Python string literal starting at `start`, taking the
     * `r` / `b` / `u` / `f` prefix (and combinations) into account.
     * For f-strings, the body of each `{expr}` is left unpainted so
     * the WORD / NUMBER / CALL passes colour the embedded Python.
     * `{{` and `}}` are literal braces; a `{expr:spec}` format spec
     * stays string-coloured.
     */
    private fun paintPythonString(out: Spannable, src: String, start: Int, palette: Palette): Int {
        val n = src.length
        var p = start
        while (p < n && "rRbBuUfF".contains(src[p])) p++
        val prefix = src.substring(start, p).lowercase()
        val isFString = 'f' in prefix
        if (p >= n) {
            paint(out, start, n, palette.string)
            return n
        }
        val quote = src[p]
        val triple = p + 2 < n && src[p + 1] == quote && src[p + 2] == quote
        val delimLen = if (triple) 3 else 1
        var i = p + delimLen
        var segStart = start
        while (i < n) {
            if (triple) {
                if (i + 2 < n && src[i] == quote && src[i + 1] == quote && src[i + 2] == quote) {
                    paint(out, segStart, i + 3, palette.string)
                    return i + 3
                }
            } else {
                if (src[i] == quote) {
                    paint(out, segStart, i + 1, palette.string)
                    return i + 1
                }
                if (src[i] == '\n') {
                    paint(out, segStart, i, palette.string)
                    return i
                }
            }
            if (src[i] == '\\' && i + 1 < n) { i += 2; continue }
            if (isFString) {
                if (src[i] == '{' && i + 1 < n && src[i + 1] == '{') { i += 2; continue }
                if (src[i] == '}' && i + 1 < n && src[i + 1] == '}') { i += 2; continue }
                if (src[i] == '{') {
                    // Paint up to and including `{`.
                    paint(out, segStart, i + 1, palette.string)
                    var depth = 1
                    var k = i + 1
                    var formatStart = -1
                    while (k < n) {
                        val c = src[k]
                        if (c == '{') depth++
                        else if (c == '}') { depth--; if (depth == 0) break }
                        else if (c == ':' && depth == 1 && formatStart < 0) formatStart = k
                        else if (!triple && c == '\n') { depth = -1; break }
                        k++
                    }
                    if (k >= n || src[k] != '}') {
                        // Unterminated interpolation: resume string paint.
                        paint(out, i + 1, k.coerceAtMost(n), palette.string)
                        i = k.coerceAtMost(n)
                        segStart = i
                        continue
                    }
                    // Expression body `[i+1, exprEnd)` stays unpainted.
                    // Format spec + closing `}` paint as string.
                    val exprEnd = if (formatStart >= 0) formatStart else k
                    paint(out, exprEnd, k + 1, palette.string)
                    i = k + 1
                    segStart = i
                    continue
                }
            }
            i++
        }
        paint(out, segStart, n, palette.string)
        return n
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
