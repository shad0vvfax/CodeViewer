package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * Basic C / C++ syntax colorizer. Follows the same shape as
 * CsharpHighlighter - keywords blue, strings brick, comments green,
 * types teal, preprocessor muted, numbers mint. Handles slash-slash
 * line and slash-star block comments, double-quoted and single-quoted
 * literals (including the `L`, `u`, `U`, `u8` prefixes), and
 * `#include` / `#define` / `#if...` preprocessor lines.
 */
object CppHighlighter : Highlighter {

    private val KEYWORDS = setOf(
        // C + C++ reserved words
        "alignas","alignof","and","and_eq","asm","auto","bitand","bitor","bool","break","case","catch",
        "char","char8_t","char16_t","char32_t","class","compl","concept","const","consteval","constexpr",
        "constinit","const_cast","continue","co_await","co_return","co_yield","decltype","default",
        "delete","do","double","dynamic_cast","else","enum","explicit","export","extern","false","final",
        "float","for","friend","goto","if","inline","int","long","module","mutable","namespace","new",
        "noexcept","not","not_eq","nullptr","operator","or","or_eq","override","private","protected",
        "public","register","reinterpret_cast","requires","restrict","return","short","signed","sizeof",
        "static","static_assert","static_cast","struct","switch","template","this","thread_local","throw",
        "true","try","typedef","typeid","typename","union","unsigned","using","virtual","void","volatile",
        "wchar_t","while","xor","xor_eq",
        // C-only / common stdlib
        "_Alignas","_Alignof","_Atomic","_Bool","_Complex","_Generic","_Imaginary","_Noreturn",
        "_Static_assert","_Thread_local","NULL","nullptr_t",
    )

    // The "built-in" type words. Already in KEYWORDS, but keeping a
    // separate set would let us paint them teal instead of blue later.
    // For basic support we leave them blue (VS does the same for most).
    private val BUILT_IN_TYPES = setOf(
        "bool","char","char8_t","char16_t","char32_t","double","float","int","long","short","signed",
        "unsigned","void","wchar_t","size_t","ssize_t","ptrdiff_t","intptr_t","uintptr_t",
        "int8_t","int16_t","int32_t","int64_t","uint8_t","uint16_t","uint32_t","uint64_t",
    )

    // Types that follow one of these keywords are painted teal.
    private val TYPE_FOLLOWERS = Regex(
        """\b(new|class|struct|union|enum|typename|typedef|throw|catch)\s+([A-Z_][\w:]*)"""
    )

    // Numbers: decimal, hex, binary, octal, float, with suffixes.
    private val NUMBER_RE = Regex(
        """\b(?:0[xX][0-9A-Fa-f']+|0[bB][01']+|0[0-7']*|\d[\d']*(?:\.\d[\d']*)?(?:[eE][+-]?\d+)?)[uUlLfFzZ]{0,3}\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    // PascalCase word followed by `::` or `.` - a type or namespace
    // qualifier, like `std::vector`, `Foo::bar`, `Logger.Info`. Scoped
    // so instance access like `obj::Member` (rare) or `ptr->x` is left
    // alone; the lookbehind keeps `X::Y::Z` from colouring `Y` as a
    // type after `::`.
    private val QUALIFIED_TYPE = Regex("""(?<![:\w])([A-Z_][A-Za-z0-9_]*)(?=::|\.)""")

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
                    // Honour string prefixes (L"..", u8"..", U".." etc.)
                    // and raw strings `R"delim(...)delim"`. For a raw
                    // string the delimiter is whatever is between `R"`
                    // and the first `(`.
                    val rawStart = detectRawStringStart(src, i)
                    val stringStart = if (rawStart.prefixLen > 0) i - rawStart.prefixLen else i
                    if (rawStart.isRaw) {
                        val end = findRawStringEnd(src, i + 1, rawStart.delimiter)
                        paint(out, stringStart, end, palette.string)
                        i = end
                    } else {
                        var j = i + 1
                        while (j < n) {
                            val ch = src[j]
                            if (ch == '"') { j++; break }
                            if (ch == '\\' && j + 1 < n) { j += 2; continue }
                            if (ch == '\n') break
                            j++
                        }
                        paint(out, stringStart, j, palette.string)
                        i = j
                    }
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
                    val end = findDirectiveEnd(src, i)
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
            if (word in BUILT_IN_TYPES || word in KEYWORDS) {
                paint(out, start, m.range.last + 1, palette.keyword)
            }
        }

        for (m in TYPE_FOLLOWERS.findAll(src)) {
            val g = m.groups[2] ?: continue
            if (isInSpan(out, g.range.first, palette.string) || isInSpan(out, g.range.first, palette.comment)) continue
            paint(out, g.range.first, g.range.last + 1, palette.type)
        }

        for (m in QUALIFIED_TYPE.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.preproc) ||
                isInSpan(out, start, palette.keyword) ||
                isInSpan(out, start, palette.type)) continue
            paint(out, start, g.range.last + 1, palette.type)
        }

        return out
    }

    private data class RawStart(val isRaw: Boolean, val prefixLen: Int, val delimiter: String)

    /**
     * Looks at what comes just before the `"` at `quoteIdx` and decides
     * whether this is a raw string (`R"delim(...)delim"`) plus how many
     * prefix characters (L, u, U, u8, R, LR, uR, UR, u8R) to tuck into
     * the painted string span. Tries the longest candidates first.
     */
    private fun detectRawStringStart(src: String, quoteIdx: Int): RawStart {
        val candidates = listOf("u8R", "LR", "uR", "UR", "R", "u8", "L", "u", "U")
        for (prefix in candidates) {
            val from = quoteIdx - prefix.length
            if (from < 0) continue
            // A preceding word character means this is an identifier, not
            // a string prefix.
            if (from > 0) {
                val before = src[from - 1]
                if (before.isLetterOrDigit() || before == '_') continue
            }
            if (src.substring(from, quoteIdx) != prefix) continue
            val isRaw = prefix.endsWith("R")
            if (!isRaw) return RawStart(false, prefix.length, "")
            val open = src.indexOf('(', quoteIdx + 1)
            if (open < 0) return RawStart(true, prefix.length, "")
            return RawStart(true, prefix.length, src.substring(quoteIdx + 1, open))
        }
        return RawStart(false, 0, "")
    }

    private fun findRawStringEnd(src: String, fromIdx: Int, delimiter: String): Int {
        val closeToken = ")" + delimiter + "\""
        val end = src.indexOf(closeToken, fromIdx)
        return if (end < 0) src.length else end + closeToken.length
    }

    private fun findDirectiveEnd(src: String, from: Int): Int {
        // A `\` at the end of a line continues the directive to the
        // next line (classic C preprocessor behaviour).
        var i = from
        val n = src.length
        while (i < n) {
            val nl = src.indexOf('\n', i)
            if (nl < 0) return n
            // Walk back from the newline over whitespace to look for
            // a trailing `\`.
            var k = nl - 1
            while (k >= from && (src[k] == ' ' || src[k] == '\t')) k--
            if (k >= from && src[k] == '\\') { i = nl + 1; continue }
            return nl
        }
        return n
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
