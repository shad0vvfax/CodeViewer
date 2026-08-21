package com.vbviewer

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
object VbHighlighter {

    data class Palette(
        val keyword: Int,
        val string: Int,
        val comment: Int,
        val type: Int,
        val preproc: Int,
        val number: Int,
    ) {
        companion object {
            val LIGHT = Palette(
                keyword = 0xFF0000FF.toInt(),
                string  = 0xFFA31515.toInt(),
                comment = 0xFF008000.toInt(),
                type    = 0xFF267F99.toInt(),
                preproc = 0xFF808080.toInt(),
                number  = 0xFF098658.toInt(),
            )
            val DARK = Palette(
                keyword = 0xFF569CD6.toInt(),
                string  = 0xFFCE9178.toInt(),
                comment = 0xFF6A9955.toInt(),
                type    = 0xFF4EC9B0.toInt(),
                preproc = 0xFF9B9B9B.toInt(),
                number  = 0xFFB5CEA8.toInt(),
            )
        }
    }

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
    private val NUMBER_RE = Regex(
        """\b(?:&H[0-9A-Fa-f]+|&O[0-7]+|&B[01]+|\d+(?:\.\d+)?(?:[EeDd][+-]?\d+)?)[LlDdFfRr!#%@]?\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_][\w]*""")

    fun highlight(src: CharSequence, palette: Palette = Palette.LIGHT): Spannable {
        val out = SpannableString(src)
        val text = src.toString()

        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '\'' -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) n else it }
                    paint(out, i, end, palette.comment)
                    i = end
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < n) {
                        if (text[j] == '"') {
                            if (j + 1 < n && text[j + 1] == '"') { j += 2; continue }
                            j++; break
                        }
                        if (text[j] == '\n') break
                        j++
                    }
                    paint(out, i, j, palette.string)
                    i = j
                }
                c == '#' && isDirectiveStart(text, i) -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) n else it }
                    paint(out, i, end, palette.preproc)
                    i = end
                }
                else -> i++
            }
        }

        val remRe = Regex("""(?m)^\s*REM\b.*$""", RegexOption.IGNORE_CASE)
        for (m in remRe.findAll(text)) paint(out, m.range.first, m.range.last + 1, palette.comment)

        for (m in NUMBER_RE.findAll(text)) {
            if (isInSpan(out, m.range.first, palette.string) || isInSpan(out, m.range.first, palette.comment)) continue
            paint(out, m.range.first, m.range.last + 1, palette.number)
        }

        for (m in WORD_RE.findAll(text)) {
            val start = m.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.preproc)) continue
            val word = m.value
            val lc = word.lowercase()
            if (lc in KEYWORDS_LC) {
                paint(out, start, m.range.last + 1, palette.keyword)
            } else if (lc in BUILT_IN_TYPES) {
                paint(out, start, m.range.last + 1, palette.type)
            }
        }

        for (m in TYPE_FOLLOWERS.findAll(text)) {
            val g = m.groups[2] ?: continue
            if (isInSpan(out, g.range.first, palette.string) || isInSpan(out, g.range.first, palette.comment)) continue
            paint(out, g.range.first, g.range.last + 1, palette.type)
        }

        return out
    }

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
