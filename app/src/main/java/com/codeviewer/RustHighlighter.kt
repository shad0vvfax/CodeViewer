package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * Rust syntax colouriser, matching the rust-analyzer / CLion defaults:
 * blue keywords and primitive types, brick strings (including raw
 * `r#"..."#` and byte `b"..."` / `b'c'` forms), green comments
 * (nestable), teal user types, gold function calls and macros,
 * muted `#[attribute]` lines like the preprocessor colour.
 */
object RustHighlighter : Highlighter {

    private val KEYWORDS = setOf(
        "as","async","await","break","const","continue","crate","dyn","else","enum","extern","false","fn",
        "for","if","impl","in","let","loop","match","mod","move","mut","pub","ref","return","Self","self",
        "static","struct","super","trait","true","type","unsafe","use","where","while","box","do","final",
        "macro","override","priv","typeof","unsized","virtual","yield","try","union","abstract","become"
    )

    private val PRIMITIVE_TYPES = setOf(
        "i8","i16","i32","i64","i128","isize","u8","u16","u32","u64","u128","usize","f32","f64",
        "bool","char","str"
    )

    private val STDLIB_TYPES = setOf(
        "String","Vec","Option","Result","Box","Rc","Arc","Cell","RefCell","HashMap","HashSet",
        "BTreeMap","BTreeSet","VecDeque","LinkedList","Mutex","RwLock","Weak","Cow","Path","PathBuf",
        "OsString","OsStr","Range","RangeInclusive","Ordering","Error","Iterator","IntoIterator",
        "FromIterator","Debug","Display","Clone","Copy","Drop","Default","PartialEq","Eq","PartialOrd",
        "Ord","Hash","Send","Sync","Sized","Unpin","Fn","FnMut","FnOnce","Pin","Future",
        // Enum variants that rust-analyzer colors as types, not calls.
        "Ok","Err","Some","None"
    )

    private val NUMBER_RE = Regex(
        """\b(?:0[xX][0-9A-Fa-f_]+|0[bB][01_]+|0[oO][0-7_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?)(?:[iuf](?:8|16|32|64|128|size))?\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    private val PASCAL_STATIC_TYPE = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)::""")
    // Anything right after a structural-punctuation boundary: generic
    // arg `<T, U>`, argument / tuple `(a, b)`, type ascription `:`,
    // comma-separated list, and the `{...}` of a `use` group or a
    // match arm brace. The `{` case is what makes the first name in
    // `use foo::bar::{First, Second}` colour the same as the rest.
    private val PASCAL_GENERIC_TYPE = Regex("""[<({:,\s]\s*([A-Z][a-z][A-Za-z0-9_]*)""")

    // Attribute lines: `#[derive(Debug)]`, `#![allow(dead_code)]`.
    private val ATTRIBUTE_START = Regex("""^\s*#!?\[""")

    // Macro invocations: `println!`, `vec!`, `format!`.
    private val MACRO_CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)!""")

    // UPPER_SNAKE constants.
    private val UPPER_SNAKE = Regex("""\b([A-Z][A-Z0-9_]*[A-Z][A-Z0-9_]*)\b""")

    private val CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val NON_CALL_KEYWORDS = setOf(
        "if","for","while","match","return","loop","async","await","move","unsafe","as","dyn"
    )

    private val LIFETIME = Regex("""'([a-z_][a-z0-9_]*)\b""")

    override fun highlight(text: CharSequence, palette: Palette): Spannable {
        val out = SpannableString(text)
        val src = text.toString()
        val n = src.length

        var i = 0
        var blockDepth = 0
        while (i < n) {
            if (blockDepth > 0) {
                var j = i
                while (j < n && blockDepth > 0) {
                    if (j + 1 < n && src[j] == '/' && src[j + 1] == '*') {
                        blockDepth++; j += 2; continue
                    }
                    if (j + 1 < n && src[j] == '*' && src[j + 1] == '/') {
                        blockDepth--; j += 2; continue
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
                    blockDepth = 1
                    i += 2
                }
                // Raw string: optional `b`, then `r`, then any number of
                // `#`, then `"`. Terminator is `"` + same number of `#`.
                (c == 'r' || (c == 'b' && i + 1 < n && src[i + 1] == 'r')) &&
                    isRawStringStart(src, i) -> {
                    val end = rawStringEnd(src, i)
                    paint(out, i, end, palette.string)
                    i = end
                }
                // Byte string `b"..."`.
                c == 'b' && i + 1 < n && src[i + 1] == '"' -> {
                    val end = skipRegularString(src, i + 1)
                    paint(out, i, end, palette.string)
                    i = end
                }
                // Byte char `b'c'`.
                c == 'b' && i + 1 < n && src[i + 1] == '\'' -> {
                    val end = skipRegularChar(src, i + 1)
                    paint(out, i, end, palette.string)
                    i = end
                }
                c == '"' -> {
                    val end = skipRegularString(src, i)
                    paint(out, i, end, palette.string)
                    i = end
                }
                c == '\'' -> {
                    // Could be a char literal or a lifetime. Peek ahead:
                    // a char literal is `'<char or escape>'`; a lifetime
                    // is `'ident` with no closing quote.
                    val lifetimeEnd = lifetimeEnd(src, i)
                    if (lifetimeEnd > 0) {
                        // Paint lifetime as keyword, matching rust-
                        // analyzer's default scheme.
                        paint(out, i, lifetimeEnd, palette.keyword)
                        i = lifetimeEnd
                    } else {
                        val end = skipRegularChar(src, i)
                        paint(out, i, end, palette.string)
                        i = end
                    }
                }
                else -> i++
            }
        }

        // Attribute lines: paint `#[...]` and `#![...]` grey like the
        // preprocessor colour on other languages.
        for (m in Regex("""^[ \t]*#!?\[[^\n]*]""", RegexOption.MULTILINE).findAll(src)) {
            paint(out, m.range.first, m.range.last + 1, palette.preproc)
        }

        for (m in NUMBER_RE.findAll(src)) {
            val s = m.range.first
            if (isInSpan(out, s, palette.string) ||
                isInSpan(out, s, palette.comment) ||
                isInSpan(out, s, palette.preproc)) continue
            paint(out, s, m.range.last + 1, palette.number)
        }

        for (m in WORD_RE.findAll(src)) {
            val start = m.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment)) continue
            val word = m.value
            when {
                word in KEYWORDS -> paint(out, start, m.range.last + 1, palette.keyword)
                word in PRIMITIVE_TYPES -> paint(out, start, m.range.last + 1, palette.keyword)
                word in STDLIB_TYPES -> paint(out, start, m.range.last + 1, palette.type)
            }
        }

        for (re in arrayOf(PASCAL_STATIC_TYPE, PASCAL_GENERIC_TYPE)) {
            for (m in re.findAll(src)) {
                val g = m.groups[1] ?: continue
                val start = g.range.first
                if (!safeToPaint(out, start, palette)) continue
                paint(out, start, g.range.last + 1, palette.type)
            }
        }

        for (m in UPPER_SNAKE.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.preproc)
        }

        // Macros: paint the name and the `!` gold like function calls.
        for (m in MACRO_CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, m.range.last + 1, palette.function)
        }

        for (m in CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val word = g.value
            if (word in NON_CALL_KEYWORDS || word in KEYWORDS ||
                word in PRIMITIVE_TYPES) continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.function)
        }

        return out
    }

    private fun isRawStringStart(src: String, i: Int): Boolean {
        var k = i
        if (src[k] == 'b') k++
        if (k >= src.length || src[k] != 'r') return false
        k++
        while (k < src.length && src[k] == '#') k++
        return k < src.length && src[k] == '"'
    }

    private fun rawStringEnd(src: String, i: Int): Int {
        var k = i
        if (src[k] == 'b') k++
        k++ // 'r'
        var hashes = 0
        while (k < src.length && src[k] == '#') { hashes++; k++ }
        k++ // opening "
        while (k < src.length) {
            if (src[k] == '"') {
                var h = 0
                var kk = k + 1
                while (h < hashes && kk < src.length && src[kk] == '#') { h++; kk++ }
                if (h == hashes) return kk
            }
            k++
        }
        return src.length
    }

    private fun skipRegularString(src: String, start: Int): Int {
        var j = start + 1
        while (j < src.length) {
            val ch = src[j]
            if (ch == '"') return j + 1
            if (ch == '\\' && j + 1 < src.length) { j += 2; continue }
            if (ch == '\n') return j
            j++
        }
        return src.length
    }

    private fun skipRegularChar(src: String, start: Int): Int {
        var j = start + 1
        while (j < src.length) {
            val ch = src[j]
            if (ch == '\\' && j + 1 < src.length) { j += 2; continue }
            if (ch == '\'') return j + 1
            if (ch == '\n') return j
            j++
        }
        return src.length
    }

    /**
     * Returns the index after a lifetime starting at `src[i]`, or `-1`
     * if the apostrophe at that position starts a char literal instead.
     */
    private fun lifetimeEnd(src: String, i: Int): Int {
        if (src[i] != '\'') return -1
        var j = i + 1
        if (j >= src.length) return -1
        if (!src[j].isLetter() && src[j] != '_') return -1
        while (j < src.length && (src[j].isLetterOrDigit() || src[j] == '_')) j++
        // A char literal ends with a closing `'`; a lifetime does not.
        return if (j < src.length && src[j] == '\'') -1 else j
    }

    private fun safeToPaint(out: Spannable, at: Int, palette: Palette): Boolean =
        !isInSpan(out, at, palette.string) &&
        !isInSpan(out, at, palette.comment) &&
        !isInSpan(out, at, palette.keyword) &&
        !isInSpan(out, at, palette.type) &&
        !isInSpan(out, at, palette.preproc) &&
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
