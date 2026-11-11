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

    // Framework / user types referenced via static access or an
    // attribute. Narrower than a blanket "PascalCase = type" heuristic -
    // that one caught property names and `.Field` access too, which VS
    // leaves uncoloured. These two patterns catch the real wins:
    //   * `Marshal.GetLastWin32Error`, `Encoding.ASCII`, `IntPtr.Zero`,
    //     `Console.WriteLine` - PascalCase word followed by `.`, with a
    //     lookbehind so `obj.Marshal.X` leaves `Marshal` alone (an
    //     instance property, not a type).
    //   * `[DllImport(...)]`, `[Flags]`, generic args in `List<Foo>` -
    //     PascalCase word immediately after `[` or `<`.
    private val PASCAL_STATIC_TYPE = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)\.""")
    private val PASCAL_ATTRIBUTE_TYPE = Regex("""[\[<]\s*([A-Z][a-z][A-Za-z0-9_]*)""")

    // PascalCase word in a declaration-ish position: followed by `?`
    // (nullable), `>` (end of template arg), `,`, or whitespace + an
    // identifier. Catches types in `MyClass obj`, `List<MyType>`,
    // `Dictionary<K, MyType>`, `MyType? nullable`, parameter lists
    // `(MyClass arg, OtherClass o)`, and return types `MyClass
    // GetIt()`. Doesn't fire on `MyClass.Prop` (handled by STATIC),
    // `MyClass(` (that's a ctor call), or `MyClass;` (a reference).
    private val DECLARATION_TYPE = Regex(
        """(?<![.:\w])([A-Z][a-z][A-Za-z0-9_]*)(?=\??\s*[,>]|\??\s+[A-Za-z_])"""
    )

    // UPPER_SNAKE_CASE constants: `MAX_SIZE`, `DEFAULT_CAPACITY`,
    // common P/Invoke flags like `PROCESS_ALL_ACCESS`, HRESULT-style
    // `S_OK` / `E_FAIL`. Requires the word to contain at least two
    // uppercase letters so `R8`, `R15`, `V8`, and template params
    // `T` / `K` stay default.
    private val MACRO = Regex("""\b([A-Z][A-Z0-9_]*[A-Z][A-Z0-9_]*)\b""")

    // Function / method call: identifier immediately followed by `(`.
    // Flow-control and cast keywords (`if`, `for`, `while`, `switch`,
    // `typeof`, `nameof`, `sizeof`, `checked`, `unchecked`, ...) are
    // filtered out via NON_CALL_KEYWORDS so they stay blue.
    private val CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val NON_CALL_KEYWORDS = setOf(
        "if","for","foreach","while","switch","return","typeof","nameof","sizeof","checked","unchecked",
        "throw","catch","new","using","lock","fixed","stackalloc","await","default","is","as","when",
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

        // Static-access, attribute and declaration-position PascalCase
        // passes - see pattern comments above for scope.
        for (re in arrayOf(PASCAL_STATIC_TYPE, PASCAL_ATTRIBUTE_TYPE, DECLARATION_TYPE)) {
            for (m in re.findAll(src)) {
                val g = m.groups[1] ?: continue
                val start = g.range.first
                if (!safeToPaint(out, start, palette)) continue
                paint(out, start, g.range.last + 1, palette.type)
            }
        }

        // UPPER_SNAKE constants / `const` identifiers. Runs after the
        // type passes so an UPPER_SNAKE type reference (rare in C#)
        // would still keep its type colour.
        for (m in MACRO.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            paint(out, start, g.range.last + 1, palette.preproc)
        }

        // Method / constructor call names.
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
        !isInSpan(out, at, palette.preproc) &&
        !isInSpan(out, at, palette.keyword) &&
        !isInSpan(out, at, palette.type) &&
        !isInSpan(out, at, palette.number)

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
