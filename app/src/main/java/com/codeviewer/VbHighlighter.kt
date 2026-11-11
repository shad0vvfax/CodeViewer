package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan

/**
 * Very small Visual Basic syntax colorizer that mirrors Visual Studio's
 * default themes. Callers pass a Palette so the same code can render on
 * a light or dark background - the DARK palette follows VS Code's
 * "Dark+" defaults, the LIGHT palette follows the classic VS light theme.
 */
object VbHighlighter : Highlighter {

    private val KEYWORDS = setOf(
        "AddHandler","AddressOf","Alias","And","AndAlso","As","Async","Await","Boolean","ByRef","Byte","ByVal",
        "Call","Case","Catch","CBool","CByte","CChar","CDate","CDbl","CDec","Char","CInt","Class","CLng","CObj",
        "Const","Continue","CSByte","CShort","CSng","CStr","CType","CUInt","CULng","CUShort","Date","Decimal",
        "Declare","Default","Delegate","Dim","DirectCast","Do","Double","Each","Else","ElseIf","End","EndIf",
        "Enum","Erase","Error","Event","Exit","False","Finally","For","Friend","Function","Get","GetType",
        "GetXMLNamespace","Global","GoSub","GoTo","Handles","If","Implements","Imports","In","Inherits",
        "Integer","Interface","Is","IsNot","Iterator","Let","Lib","Like","Long","Loop","Me","Mod","Module",
        "MustInherit","MustOverride","MyBase","MyClass","Namespace","Narrowing","New","Next","Not","Nothing",
        "NotInheritable","NotOverridable","Object","Of","On","Operator","Option","Optional","Or","OrElse",
        "Out","Overloads","Overridable","Overrides","ParamArray","Partial","Private","Property","Protected",
        "Public","RaiseEvent","ReadOnly","ReDim","REM","RemoveHandler","Resume","Return","SByte","Select",
        "Set","Shadows","Shared","Short","Single","Static","Step","Stop","String","Structure","Sub",
        "SyncLock","Then","Throw","To","True","Try","TryCast","TypeOf","UInteger","ULong","UShort","Using",
        "Variant","Wend","When","While","Widening","With","WithEvents","WriteOnly","Xor","Yield"
    )
    private val KEYWORDS_LC = KEYWORDS.map { it.lowercase() }.toHashSet()

    private val BUILT_IN_TYPES = setOf(
        "Boolean","Byte","Char","Date","Decimal","Double","Integer","Long","Object",
        "SByte","Short","Single","String","UInteger","ULong","UShort","Variant"
    ).map { it.lowercase() }.toHashSet()

    private val TYPE_FOLLOWERS = Regex(
        """\b(As|Inherits|Implements|Of|Is|IsNot|New|GetType|TryCast|DirectCast|CType)\s+([\w.]+)""",
        RegexOption.IGNORE_CASE
    )
    // VB hex / octal / binary literals start with `&`, which isn't a
    // word character, so `\b` can't anchor the left side. Use a
    // lookbehind / lookahead of "no word char or dot" instead.
    //
    // Suffix set covers every typed-literal letter VB.NET recognises:
    //   S / US    - Short / UShort
    //   I / UI    - Integer / UInteger
    //   L / UL    - Long / ULong
    //   F         - Single (float)
    //   R         - Double
    //   D         - Decimal
    //   ! # % @   - legacy type-char suffixes (Single, Double, Integer,
    //               Decimal)
    // Case-insensitive on both the base prefix (`&H` / `&h`) and the
    // suffix so hand-written literals stay fully coloured.
    private val NUMBER_RE = Regex(
        """(?<![\w.])(?:&[Hh][0-9A-Fa-f]+|&[Oo][0-7]+|&[Bb][01]+|\d+(?:\.\d+)?(?:[EeDd][+-]?\d+)?)(?:[Uu][SsIiLl]|[SsIiLlRrFfDd!#%@])?(?![\w.])"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    // Framework / user types referenced via static access or an
    // attribute. Narrower than a blanket "PascalCase = type" heuristic -
    // that one caught property names like `Succeeded`, method names like
    // `Ok` / `Fail`, and `.Message` style member access, which VS leaves
    // uncoloured. These two patterns catch the real wins:
    //   * `Marshal.GetLastWin32Error`, `Encoding.ASCII`, `IntPtr.Zero` -
    //     PascalCase word followed by `.`, with a lookbehind so
    //     `obj.Marshal.X` leaves `Marshal` alone (an instance property).
    //   * `<DllImport(...)>`, `<Flags()>` - PascalCase word immediately
    //     after `<` or `[` (VB uses `<`, C# uses `[` but both apply
    //     because VB sometimes borrows bracket syntax too).
    private val PASCAL_STATIC_TYPE = Regex("""(?<![.\w])([A-Z][a-z][A-Za-z0-9_]*)\.""")
    private val PASCAL_ATTRIBUTE_TYPE = Regex("""[<\[]\s*([A-Z][a-z][A-Za-z0-9_]*)""")

    // UPPER_SNAKE_CASE constants: `Const MAX_RETRIES = 5`, P/Invoke
    // flag macros like `PROCESS_ALL_ACCESS`, `FILE_SHARE_READ`, VK
    // key codes, HRESULTs like `S_OK` / `E_FAIL`. Requires the word
    // to contain at least two uppercase letters, so single-letter +
    // digit names like GP registers (`R8`, `R15`), model numbers
    // (`V8`), and template params `T` / `K` stay default.
    private val MACRO = Regex("""\b([A-Z][A-Z0-9_]*[A-Z][A-Z0-9_]*)\b""")

    // Function / method call: `Name(` or `Name (`. VB uses parens
    // everywhere (a Sub call or an array access are both `Name(...)`
    // and the highlighter can't tell them apart without a symbol
    // table; colouring both as "function" is the closest we get and
    // matches VS. Flow-control pseudo-calls (`If`, `While`, ...) are
    // filtered via NON_CALL_KEYWORDS.
    private val CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val NON_CALL_KEYWORDS_LC = setOf(
        "if","for","while","select","case","catch","using","set","get","let","return","throw",
        "new","gettype","typeof","nameof","directcast","trycast","ctype","addressof","isnot","is",
        "nothing","dim","redim","erase",
    )

    override fun highlight(text: CharSequence, palette: Palette): Spannable {
        val out = SpannableString(text)
        val src = text.toString()

        var i = 0
        val n = src.length
        while (i < n) {
            val c = src[i]
            when {
                c == '\'' -> {
                    val end = src.indexOf('\n', i).let { if (it < 0) n else it }
                    paint(out, i, end, palette.comment)
                    i = end
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < n) {
                        if (src[j] == '"') {
                            if (j + 1 < n && src[j + 1] == '"') { j += 2; continue }
                            j++; break
                        }
                        if (src[j] == '\n') break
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

        val remRe = Regex("""(?m)^\s*REM\b.*$""", RegexOption.IGNORE_CASE)
        for (m in remRe.findAll(src)) paint(out, m.range.first, m.range.last + 1, palette.comment)

        for (m in NUMBER_RE.findAll(src)) {
            if (isInSpan(out, m.range.first, palette.string) || isInSpan(out, m.range.first, palette.comment)) continue
            paint(out, m.range.first, m.range.last + 1, palette.number)
        }

        for (m in WORD_RE.findAll(src)) {
            val start = m.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.preproc)) continue
            val word = m.value
            val lc = word.lowercase()
            // Built-in-types check first: VB primitives like Integer /
            // String / Boolean are in both sets but VS colours them as
            // types, not keywords.
            if (lc in BUILT_IN_TYPES) {
                paint(out, start, m.range.last + 1, palette.type)
            } else if (lc in KEYWORDS_LC) {
                paint(out, start, m.range.last + 1, palette.keyword)
            }
        }

        for (m in TYPE_FOLLOWERS.findAll(src)) {
            val g = m.groups[2] ?: continue
            if (isInSpan(out, g.range.first, palette.string) || isInSpan(out, g.range.first, palette.comment)) continue
            paint(out, g.range.first, g.range.last + 1, palette.type)
        }

        // Static-access and attribute PascalCase passes - see pattern
        // comments above for scope.
        for (re in arrayOf(PASCAL_STATIC_TYPE, PASCAL_ATTRIBUTE_TYPE)) {
            for (m in re.findAll(src)) {
                val g = m.groups[1] ?: continue
                val start = g.range.first
                if (!safeToPaint(out, start, palette)) continue
                paint(out, start, g.range.last + 1, palette.type)
            }
        }

        // UPPER_SNAKE constants / P/Invoke flag macros. Skip when the
        // identifier is the NAME being declared (`Const FOO = ...`,
        // `Dim FOO As ...`, `Sub FOO(...)`, `Function FOO(...)`,
        // `Property FOO As ...`, etc.) - VS leaves declaration names
        // default and only colours the identifier at use sites.
        for (m in MACRO.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (!safeToPaint(out, start, palette)) continue
            if (isVbDeclarationName(src, start)) continue
            paint(out, start, g.range.last + 1, palette.preproc)
        }

        // Function / method call names.
        for (m in CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val wordLc = g.value.lowercase()
            if (wordLc in NON_CALL_KEYWORDS_LC || wordLc in KEYWORDS_LC || wordLc in BUILT_IN_TYPES) continue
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

    // Walks backward from `at` over whitespace, then reads one word,
    // and returns true when that word is a VB declaration introducer
    // (`Const`, `Dim`, `Sub`, `Function`, `Property`, `Event`,
    // `Declare`, `Delegate`, `Enum`, `Class`, `Structure`, `Module`,
    // `Interface`). Lets the MACRO pass leave the declared name itself
    // uncoloured while still painting references at use sites.
    private fun isVbDeclarationName(src: String, at: Int): Boolean {
        var k = at - 1
        while (k >= 0 && (src[k] == ' ' || src[k] == '\t')) k--
        if (k < 0) return false
        val wordEnd = k + 1
        while (k >= 0 && (src[k].isLetter() || src[k].isDigit() || src[k] == '_')) k--
        val word = src.substring(k + 1, wordEnd).lowercase()
        return word in DECLARATION_KEYWORDS_LC
    }

    private val DECLARATION_KEYWORDS_LC = setOf(
        "const","dim","sub","function","property","event","declare","delegate",
        "enum","class","structure","module","interface",
    )

    private fun isDirectiveStart(text: String, i: Int): Boolean {
        var k = i - 1
        while (k >= 0) {
            val ch = text[k]
            if (ch == '\n') return true
            if (!ch.isWhitespace()) return false
            k--
        }
        return true
    }

    private fun paint(sp: Spannable, start: Int, end: Int, color: Int, bold: Boolean = false) {
        if (start >= end) return
        sp.setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (bold) sp.setSpan(StyleSpan(android.graphics.Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun isInSpan(sp: Spannable, at: Int, color: Int): Boolean {
        val spans = sp.getSpans(at, at + 1, ForegroundColorSpan::class.java)
        return spans.any { it.foregroundColor == color }
    }
}
