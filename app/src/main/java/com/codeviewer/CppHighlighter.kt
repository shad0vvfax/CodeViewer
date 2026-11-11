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
        // MSVC extensions (double-underscore keywords and attribute
        // annotations). VS paints these blue like any other keyword.
        "__declspec","__cdecl","__stdcall","__fastcall","__thiscall","__vectorcall","__clrcall",
        "__forceinline","__inline","__ptr32","__ptr64","__restrict","__sptr","__uptr","__unaligned",
        "__w64","__based","__event","__except","__finally","__hook","__identifier","__if_exists",
        "__if_not_exists","__interface","__leave","__multiple_inheritance","__single_inheritance",
        "__virtual_inheritance","__raise","__super","__try","__try_cast","__unhook","__uuidof",
        "__pragma","__asm","__alignof","__nullable","__nonnull","__null_unspecified",
        // Win32 / COM calling-convention annotation macros. Not strictly
        // keywords but VS paints them the same so the eye reads `WINAPI
        // Foo(...)` the same as `__stdcall Foo(...)`.
        "WINAPI","APIENTRY","CALLBACK","WINAPIV","STDMETHODCALLTYPE","STDAPICALLTYPE","STDAPIVCALLTYPE",
        "STDMETHODIMP","NTAPI","NTSYSAPI","NTSYSCALLAPI","WINBASEAPI","WINUSERAPI","WINGDIAPI",
        "WINADVAPI","WINOLEAPI","WINOLECTLAPI","WINSHELLAPI","OLEAUTAPI","PASCAL","FAR","NEAR",
    )

    // Language primitives. VS paints these blue, same as a keyword.
    private val BUILT_IN_TYPES = setOf(
        "bool","char","char8_t","char16_t","char32_t","double","float","int","long","short","signed",
        "unsigned","void","wchar_t",
    )

    // C stdlib and Win32 / COM / MFC types. VS paints these teal, like
    // user types. Kept as a separate set from BUILT_IN_TYPES so we can
    // colour them with palette.type instead of palette.keyword.
    private val LIBRARY_TYPES = setOf(
        // <stddef.h> / <stdint.h> / <sys/types.h>
        "size_t","ssize_t","ptrdiff_t","intptr_t","uintptr_t","off_t","time_t","clock_t","pid_t",
        "mode_t","wchar_t","wint_t","mbstate_t","fpos_t","sig_atomic_t","div_t","ldiv_t","FILE","va_list",
        "int8_t","int16_t","int32_t","int64_t","uint8_t","uint16_t","uint32_t","uint64_t",
        "int_fast8_t","int_fast16_t","int_fast32_t","int_fast64_t",
        "uint_fast8_t","uint_fast16_t","uint_fast32_t","uint_fast64_t",
        "int_least8_t","int_least16_t","int_least32_t","int_least64_t",
        "uint_least8_t","uint_least16_t","uint_least32_t","uint_least64_t",
        // Core Win32 integer / pointer aliases
        "BOOL","BOOLEAN","BYTE","CCHAR","CHAR","WCHAR","TCHAR","SHORT","USHORT","WORD","DWORD","DWORDLONG",
        "DWORD32","DWORD64","INT","INT8","INT16","INT32","INT64","UINT","UINT8","UINT16","UINT32","UINT64",
        "LONG","LONG32","LONG64","LONGLONG","ULONG","ULONG32","ULONG64","ULONGLONG","QWORD","FLOAT","DOUBLE",
        "SIZE_T","SSIZE_T","INT_PTR","UINT_PTR","LONG_PTR","ULONG_PTR","DWORD_PTR","HALF_PTR","UHALF_PTR",
        // Win32 handles
        "HANDLE","HWND","HDC","HBITMAP","HBRUSH","HFONT","HICON","HINSTANCE","HKEY","HMENU","HMODULE",
        "HPALETTE","HPEN","HRGN","HRSRC","HTREEITEM","HLOCAL","HGLOBAL","HGDIOBJ","HKL","HCURSOR",
        "HRESULT","NTSTATUS","LRESULT","WPARAM","LPARAM","LCID","LANGID","ATOM","SOCKET",
        // Win32 string pointers
        "LPSTR","LPCSTR","LPWSTR","LPCWSTR","LPTSTR","LPCTSTR","LPCCH","LPCH","PSTR","PCSTR","PWSTR","PCWSTR",
        "PTSTR","PCTSTR","BSTR","OLECHAR","LPOLESTR","LPCOLESTR",
        // Win32 generic pointers / misc
        "LPVOID","LPCVOID","PVOID","PCVOID","PBYTE","LPBYTE","PBOOL","LPBOOL","LPWORD","LPDWORD","LPLONG",
        "LPINT","LPUINT","LPFLOAT","LPDOUBLE","LPMSG","LPHANDLE","PHANDLE","PWCHAR","LPFILETIME","FILETIME",
        "SYSTEMTIME","POINT","POINTL","POINTS","RECT","RECTL","SIZE","SIZEL","COLORREF","COLORMATRIX",
        "SOCKADDR","SOCKADDR_IN","OVERLAPPED","SECURITY_ATTRIBUTES","SECURITY_DESCRIPTOR","STARTUPINFO",
        "PROCESS_INFORMATION","CRITICAL_SECTION","SRWLOCK","CONDITION_VARIABLE","GUID","CLSID","IID","REFIID",
        "HMONITOR","HTHUMBNAIL","HSTRING","VARIANT","SAFEARRAY","IUnknown","IDispatch",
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
    // qualifier, like `std::vector`, `Foo::bar`, `Logger.Info`. The
    // lookbehind keeps `X::Y::Z` from colouring `Y` as a type.
    private val QUALIFIED_TYPE = Regex("""(?<![:\w])([A-Z_][A-Za-z0-9_]*)(?=::|\.)""")

    // PascalCase identifier in a declaration-ish position: followed
    // immediately by `*`, `&`, `>` (template arg close), `,` (next
    // template arg / parameter), or whitespace + another identifier.
    // Catches `MyClass obj`, `MyClass* ptr`, `const MyClass& ref`,
    // parameter types `(MyClass arg, OtherClass o)`, template args
    // `vector<MyType>`, and return types `MyClass getIt()`.
    private val PASCAL_DECLARATION_TYPE = Regex(
        """(?<![.:\w])([A-Z][a-z][A-Za-z0-9_]*)(?=\s*[*&,>]|\s+[A-Za-z_])"""
    )

    // UPPER_SNAKE identifier in a declaration-ish position - stricter
    // than the PascalCase variant on purpose. `,` is NOT accepted,
    // because `fn(MEM_RESERVE | MEM_COMMIT, PAGE_EXECUTE_READWRITE)`
    // would then paint `MEM_COMMIT` teal while leaving the others grey.
    // Required context: `*`, `&`, `>`, or whitespace + identifier.
    private val UPPER_DECLARATION_TYPE = Regex(
        """(?<![.:\w])([A-Z][A-Z0-9_]+)(?=\s*[*&>]|\s+[A-Za-z_])"""
    )

    // C-style cast: `(Type)x` or `(Type*)x`. The lookbehind rejects a
    // preceding word char so a function call like `foo(BAR)` doesn't
    // get its argument painted as a type.
    private val CAST_TYPE = Regex(
        """(?<![A-Za-z0-9_])\(\s*([A-Z_][A-Za-z0-9_]*)\s*\*?\s*\)"""
    )

    // The type operand of `sizeof`, `typeid`, `alignof`, `typeof`,
    // `decltype`, `_Alignof`. Those operators' `(` is adjacent to a
    // keyword so CAST_TYPE's lookbehind ignores them.
    private val SIZEOF_TYPE = Regex(
        """\b(?:sizeof|typeid|alignof|typeof|decltype|_Alignof)\s*\(\s*([A-Z_][A-Za-z0-9_]*)\s*\*?\s*\)"""
    )

    // Microsoft pointer-typedef convention: `PIMAGE_*`, `PFN_*`,
    // `PPEB*`, `PLIST_*`, `PWSTR`, `PDWORD`, `PWORD`, and so on - all
    // pointer-to-struct typedefs. Listing every one is a losing game,
    // so match the prefixes plus a few commonly-used single-word ones.
    // Painted teal wherever they appear.
    private val WIN32_POINTER_TYPE = Regex(
        """\b(PIMAGE_[A-Z0-9_]+|LDR_[A-Z0-9_]+|PPEB(?:_[A-Z0-9_]+)?|PLIST_ENTRY|PFN_[A-Z0-9_]+|PWSTR|PCSTR|PCWSTR|PDWORD|PWORD|PBYTE|PBOOL|PINT|PUINT|PFLOAT|PDOUBLE|PHANDLE|PCHAR|PWCHAR|PSHORT|PUSHORT|PSIZE_T|PULONG|PULONG_PTR|PLONG|PLONG_PTR|PNTSTATUS|PLARGE_INTEGER|PULARGE_INTEGER|PGUID|PCGUID|PRTL_[A-Z0-9_]+|RTL_[A-Z0-9_]+|_?LDR_DATA_TABLE_ENTRY)\b"""
    )

    // UPPER_SNAKE_CASE identifiers: macros and `#define` constants like
    // `MAX_PATH`, `WM_CLOSE`, `S_OK`, `PROCESS_ALL_ACCESS`, `NULL`,
    // `TRUE`, `FALSE`. Requires the word to contain at least two
    // uppercase letters so single-letter + digit names like GP
    // registers (`R8`, `R15`), model numbers (`V8`, `W2K` matches,
    // but `R8` doesn't), and template params `T` / `K` stay default.
    private val MACRO = Regex("""\b([A-Z][A-Z0-9_]*[A-Z][A-Z0-9_]*)\b""")

    // Function / method call: identifier immediately followed by `(`.
    // Keywords that also take a parenthesised head (`if`, `for`,
    // `while`, `switch`, `sizeof`, `static_cast`, ...) are filtered out
    // in code before painting.
    private val CALL = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    // Identifiers that look like a call but aren't user-defined calls;
    // they keep their keyword colour instead.
    private val NON_CALL_KEYWORDS = setOf(
        "if","for","while","switch","return","sizeof","typeid","alignof","alignas",
        "noexcept","throw","catch","new","delete","do","else","case","typeof","decltype",
        "static_cast","dynamic_cast","reinterpret_cast","const_cast",
        "static_assert","defined","requires","concept",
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
                    // A trailing `// ...` on the same line is still a
                    // comment, not part of the directive; paint them
                    // separately so the comment keeps its green.
                    val commentStart = findLineCommentIn(src, i, end)
                    if (commentStart >= 0) {
                        paint(out, i, commentStart, palette.preproc)
                        paint(out, commentStart, end, palette.comment)
                    } else {
                        paint(out, i, end, palette.preproc)
                    }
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

        // Word pass: primitives / keywords in blue, Win32 and stdlib
        // library types in teal.
        for (m in WORD_RE.findAll(src)) {
            val start = m.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.preproc)) continue
            val word = m.value
            when {
                word in BUILT_IN_TYPES -> paint(out, start, m.range.last + 1, palette.keyword)
                word in KEYWORDS -> paint(out, start, m.range.last + 1, palette.keyword)
                word in LIBRARY_TYPES -> paint(out, start, m.range.last + 1, palette.type)
            }
        }

        // Explicit-keyword type references: `new Foo`, `class Bar`,
        // `catch (Exc e)`, ...
        for (m in TYPE_FOLLOWERS.findAll(src)) {
            val g = m.groups[2] ?: continue
            if (safeToPaint(out, g.range.first, palette)) {
                paint(out, g.range.first, g.range.last + 1, palette.type)
            }
        }

        // `Foo::bar`, `Logger.info` etc.
        for (m in QUALIFIED_TYPE.findAll(src)) {
            val g = m.groups[1] ?: continue
            if (safeToPaint(out, g.range.first, palette)) {
                paint(out, g.range.first, g.range.last + 1, palette.type)
            }
        }

        // Microsoft pointer-typedef convention wherever it appears.
        for (m in WIN32_POINTER_TYPE.findAll(src)) {
            val g = m.groups[1] ?: continue
            if (safeToPaint(out, g.range.first, palette)) {
                paint(out, g.range.first, g.range.last + 1, palette.type)
            }
        }

        // `MyClass obj;`, `MyClass* ptr`, parameter types, template args.
        for (re in arrayOf(PASCAL_DECLARATION_TYPE, UPPER_DECLARATION_TYPE)) {
            for (m in re.findAll(src)) {
                val g = m.groups[1] ?: continue
                if (safeToPaint(out, g.range.first, palette)) {
                    paint(out, g.range.first, g.range.last + 1, palette.type)
                }
            }
        }

        // `(Type)expr` C-style cast.
        for (m in CAST_TYPE.findAll(src)) {
            val g = m.groups[1] ?: continue
            if (safeToPaint(out, g.range.first, palette)) {
                paint(out, g.range.first, g.range.last + 1, palette.type)
            }
        }

        // `sizeof(Type)`, `typeid(Type)`, `alignof(Type)`, `decltype(Type)`.
        for (m in SIZEOF_TYPE.findAll(src)) {
            val g = m.groups[1] ?: continue
            if (safeToPaint(out, g.range.first, palette)) {
                paint(out, g.range.first, g.range.last + 1, palette.type)
            }
        }

        // UPPER_SNAKE macros / `#define` constants. Runs after the type
        // passes so Win32 UPPER_SNAKE types (DWORD, HRESULT, ...) keep
        // their type colour.
        for (m in MACRO.findAll(src)) {
            val g = m.groups[1] ?: continue
            val start = g.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.preproc) ||
                isInSpan(out, start, palette.keyword) ||
                isInSpan(out, start, palette.type)) continue
            paint(out, start, g.range.last + 1, palette.preproc)
        }

        // Function / method call names: identifier immediately followed
        // by `(`, unless the identifier is a control-flow keyword.
        for (m in CALL.findAll(src)) {
            val g = m.groups[1] ?: continue
            val word = g.value
            if (word in NON_CALL_KEYWORDS || word in KEYWORDS || word in BUILT_IN_TYPES) continue
            val start = g.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.preproc) ||
                isInSpan(out, start, palette.keyword) ||
                isInSpan(out, start, palette.type)) continue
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

    /**
     * Returns the index of the first slash-slash or slash-star
     * comment-opener inside the directive range `[from, end)` that
     * isn't inside a string or char literal - or -1 if the directive
     * carries no inline comment. Lets the preprocessor pass paint
     * the `#define ...` part grey and the trailing `// comment`
     * green separately.
     */
    private fun findLineCommentIn(src: String, from: Int, end: Int): Int {
        var k = from
        while (k < end - 1) {
            when (src[k]) {
                '"' -> {
                    k++
                    while (k < end && src[k] != '"') {
                        if (src[k] == '\\' && k + 1 < end) k++
                        k++
                    }
                    if (k < end) k++
                }
                '\'' -> {
                    k++
                    while (k < end && src[k] != '\'') {
                        if (src[k] == '\\' && k + 1 < end) k++
                        k++
                    }
                    if (k < end) k++
                }
                '/' -> {
                    val next = src[k + 1]
                    if (next == '/' || next == '*') return k
                    k++
                }
                else -> k++
            }
        }
        return -1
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
