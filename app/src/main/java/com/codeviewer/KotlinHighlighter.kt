package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * Kotlin syntax colouriser, matching the Android Studio / IntelliJ
 * defaults: blue hard & soft keywords, brick strings (including
 * triple-quoted raw strings and `${expr}` templates), green comments
 * (nestable), teal types, gold function calls, and annotation names
 * (`@Composable`, `@file:JvmName`) painted teal.
 */
object KotlinHighlighter : Highlighter {

    // Hard keywords - always keywords, no matter the context.
    private val HARD_KEYWORDS = setOf(
        "as","break","class","continue","do","else","false","for","fun","if","in","interface","is","null",
        "object","package","return","super","this","throw","true","try","typealias","typeof","val","var",
        "when","while"
    )

    // Soft / modifier / contextual keywords. VS / IntelliJ paint these
    // blue in their declaration position; we paint them blue everywhere
    // the same as other highlighters here, since distinguishing their
    // position would require a real parser.
    private val SOFT_KEYWORDS = setOf(
        "abstract","actual","annotation","by","catch","companion","const","constructor","crossinline","data",
        "dynamic","enum","expect","external","field","file","final","finally","get","import","infix","init",
        "inline","inner","internal","lateinit","noinline","open","operator","out","override","private",
        "protected","public","reified","sealed","set","suspend","tailrec","value","vararg","where","delegate",
        "property","receiver","param","setparam","it"
    )

    // Common stdlib types that read as types in any context.
    private val BUILT_IN_TYPES = setOf(
        "Any","Array","Boolean","Byte","Char","Double","Float","Int","Long","Nothing","Number","Short",
        "String","Unit","List","Map","MutableList","MutableMap","MutableSet","Set","Collection",
        "Iterable","Iterator","Pair","Triple","Sequence","Throwable","Comparable","CharSequence","Regex",
        "Result"
    )

    private val NUMBER_RE = Regex(
        """\b(?:0[xX][0-9A-Fa-f_]+|0[bB][01_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?)[uUlLfFdD]{0,2}\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    private val PASCAL_STATIC_TYPE = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)\.""")
    private val PASCAL_GENERIC_TYPE = Regex("""<\s*([A-Z][a-z][A-Za-z0-9_]*)""")

    // Kotlin type annotations sit AFTER the name: `val x: Foo`,
    // `fun bar(): Baz`, `: Interface`. Catch the PascalCase word that
    // directly follows `:` (with no `.` in front, which would be a
    // package-qualified reference we already paint via STATIC).
    private val COLON_TYPE = Regex(""":\s*([A-Z][a-z][A-Za-z0-9_]*)""")

    // Annotations: `@Composable`, `@file:JvmName`, `@param:Foo`.
    // Captures the whole annotation form including the `@`.
    private val ANNOTATION = Regex("""@(?:\w+:)?([A-Za-z_][\w.]*)""")

    // UPPER_SNAKE constants, same filter as the other highlighters.
    private val MACRO = Regex("""\b([A-Z][A-Z0-9_]*[A-Z][A-Z0-9_]*)\b""")

    // Constructor-looking call: PascalCase name directly before `(`, not
    // preceded by `.`. Kotlin has no `new`, so constructor calls look
    // identical to function calls; this pass promotes them to the type
    // colour.
    private val CTOR_CALL = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)\s*\(""")

    private val CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val NON_CALL_KEYWORDS = setOf(
        "if","for","while","when","return","throw","catch","super","this","do"
    )

    override fun highlight(text: CharSequence, palette: Palette): Spannable {
        val out = SpannableString(text)
        val src = text.toString()
        val n = src.length

        var i = 0
        var blockCommentDepth = 0
        while (i < n) {
            if (blockCommentDepth > 0) {
                // Kotlin block comments nest. Scan to the next `/*` or `*/`.
                var j = i
                while (j < n && blockCommentDepth > 0) {
                    if (j + 1 < n && src[j] == '/' && src[j + 1] == '*') {
                        blockCommentDepth++; j += 2; continue
                    }
                    if (j + 1 < n && src[j] == '*' && src[j + 1] == '/') {
                        blockCommentDepth--; j += 2; continue
                    }
                    j++
                }
                paint(out, i, j, palette.comment)
                i = j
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
                    blockCommentDepth = 1
                    i += 2
                }
                // Regular or triple-quoted string. paintKotlinString
                // leaves `$ident` and `${expr}` interpolation bodies
                // unpainted so the WORD / NUMBER / CALL passes can
                // colour the embedded code.
                c == '"' -> {
                    i = paintKotlinString(out, src, i, palette)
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
                word in HARD_KEYWORDS -> paint(out, start, m.range.last + 1, palette.keyword)
                word in SOFT_KEYWORDS -> paint(out, start, m.range.last + 1, palette.keyword)
                word in BUILT_IN_TYPES -> paint(out, start, m.range.last + 1, palette.type)
            }
        }

        for (re in arrayOf(PASCAL_STATIC_TYPE, PASCAL_GENERIC_TYPE, COLON_TYPE)) {
            for (m in re.findAll(src)) {
                val g = m.groups[1] ?: continue
                val start = g.range.first
                if (!safeToPaint(out, start, palette)) continue
                paint(out, start, g.range.last + 1, palette.type)
            }
        }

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

        // Constructor-looking calls (`Foo(...)`) before the general
        // function-call pass, so they come out teal rather than gold.
        for (m in CTOR_CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.type)
        }

        for (m in CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val word = g.value
            if (word in NON_CALL_KEYWORDS || word in HARD_KEYWORDS || word in SOFT_KEYWORDS) continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.function)
        }

        return out
    }

    /**
     * Paint a Kotlin string literal starting at `start`, leaving the
     * body of each `$ident` / `${expr}` interpolation unpainted so the
     * later passes colour the embedded code with its normal rules.
     * The leading `$` or `${` and trailing `}` are painted as string so
     * the delimiters remain visually part of the literal.
     */
    private fun paintKotlinString(out: Spannable, src: String, start: Int, palette: Palette): Int {
        val n = src.length
        val triple = start + 2 < n && src[start + 1] == '"' && src[start + 2] == '"'
        val delimLen = if (triple) 3 else 1
        var i = start + delimLen
        var segStart = start
        while (i < n) {
            if (triple) {
                if (i + 2 < n && src[i] == '"' && src[i + 1] == '"' && src[i + 2] == '"') {
                    paint(out, segStart, i + 3, palette.string)
                    return i + 3
                }
            } else {
                if (src[i] == '"') {
                    paint(out, segStart, i + 1, palette.string)
                    return i + 1
                }
                if (src[i] == '\\' && i + 1 < n) { i += 2; continue }
                if (src[i] == '\n') {
                    paint(out, segStart, i, palette.string)
                    return i
                }
            }
            if (src[i] == '$' && i + 1 < n) {
                val nxt = src[i + 1]
                if (nxt == '{') {
                    // Paint up to and including `${`.
                    paint(out, segStart, i + 2, palette.string)
                    var depth = 1
                    var k = i + 2
                    while (k < n) {
                        when (src[k]) {
                            '{' -> depth++
                            '}' -> { depth--; if (depth == 0) break }
                        }
                        k++
                    }
                    if (k < n && src[k] == '}') {
                        // Paint the closing `}` as string.
                        paint(out, k, k + 1, palette.string)
                        i = k + 1
                    } else {
                        i = k
                    }
                    segStart = i
                    continue
                }
                if (nxt.isLetter() || nxt == '_') {
                    // Paint up to and including `$`. The identifier body
                    // is left unpainted for later passes.
                    paint(out, segStart, i + 1, palette.string)
                    var k = i + 1
                    while (k < n && (src[k].isLetterOrDigit() || src[k] == '_')) k++
                    i = k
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
