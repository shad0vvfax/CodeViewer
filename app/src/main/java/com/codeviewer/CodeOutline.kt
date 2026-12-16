package com.codeviewer

import android.text.Spannable

/**
 * Types the viewer's navigation dropdowns are built from. Shared across
 * every language: each per-language parser (VbParser, CsharpParser, ...)
 * returns the same shape so ViewerActivity can drive the UI without
 * knowing which language it is looking at.
 */
class TypeNode(
    val kind: String,               // e.g. "Class", "Module", "Struct", "Interface", "Enum", "Record"
    val name: String,
    val qualifiedName: String,      // includes namespace + nesting
    val line: Int,                  // 0-based line index of declaration
    val members: List<MemberNode>,
    val nestedTypes: List<TypeNode>
)

data class MemberNode(
    val kind: String,               // e.g. "Method", "Function", "Property", "Field", "EnumValue", "Constructor", ...
    val name: String,
    val signature: String,          // pretty label shown in the dropdown
    val line: Int
)

data class ParseResult(
    val types: List<TypeNode>,
    /** Members declared outside any type (rare, but valid in some languages). */
    val fileLevel: List<MemberNode>
)

interface CodeParser {
    fun parse(source: String): ParseResult
}

interface Highlighter {
    fun highlight(text: CharSequence, palette: Palette): Spannable
}

/**
 * Foreground colours the highlighter applies to each token kind, so
 * every language ships one palette shared between VS Light and VS Dark.
 */
data class Palette(
    val keyword: Int,
    val string: Int,
    val comment: Int,
    val type: Int,
    val preproc: Int,
    val number: Int,
    val function: Int,
) {
    companion object {
        val LIGHT = Palette(
            keyword  = 0xFF0000FF.toInt(),
            string   = 0xFFA31515.toInt(),
            comment  = 0xFF008000.toInt(),
            type     = 0xFF267F99.toInt(),
            preproc  = 0xFF808080.toInt(),
            number   = 0xFF098658.toInt(),
            function = 0xFF795E26.toInt(),
        )
        val DARK = Palette(
            keyword  = 0xFF569CD6.toInt(),
            string   = 0xFFCE9178.toInt(),
            comment  = 0xFF6A9955.toInt(),
            type     = 0xFF4EC9B0.toInt(),
            preproc  = 0xFF9B9B9B.toInt(),
            number   = 0xFFB5CEA8.toInt(),
            function = 0xFFDCDCAA.toInt(),
        )
    }
}

/**
 * Languages the viewer knows how to parse. Add a new one by extending
 * this enum with an extension set and wiring parserFor / highlighterFor
 * in LanguageSupport.
 */
enum class Language(val displayName: String, val extensions: Set<String>) {
    VB("Visual Basic .NET", setOf("vb")),
    CSHARP("C#", setOf("cs")),
    CPP("C / C++", setOf("c", "cc", "cpp", "cxx", "c++", "h", "hh", "hpp", "hxx", "h++", "ipp", "tpp", "inl")),
    JAVA("Java", setOf("java")),
    KOTLIN("Kotlin", setOf("kt", "kts")),
    PYTHON("Python", setOf("py", "pyw", "pyi")),
    GO("Go", setOf("go")),
    RUST("Rust", setOf("rs")),
    ASM("x86 / x64 Assembly", setOf("asm", "s", "inc", "nasm", "masm")),
    ;

    companion object {
        fun forFilename(name: String?): Language {
            val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
            return entries.firstOrNull { ext in it.extensions } ?: VB
        }
    }
}

object LanguageSupport {
    fun parserFor(lang: Language): CodeParser = when (lang) {
        Language.VB -> VbParser
        Language.CSHARP -> CsharpParser
        Language.CPP -> CppParser
        Language.JAVA -> JavaParser
        Language.KOTLIN -> KotlinParser
        Language.PYTHON -> PythonParser
        Language.GO -> GoParser
        Language.RUST -> RustParser
        Language.ASM -> AsmParser
    }

    fun highlighterFor(lang: Language): Highlighter = when (lang) {
        Language.VB -> VbHighlighter
        Language.CSHARP -> CsharpHighlighter
        Language.CPP -> CppHighlighter
        Language.JAVA -> JavaHighlighter
        Language.KOTLIN -> KotlinHighlighter
        Language.PYTHON -> PythonHighlighter
        Language.GO -> GoHighlighter
        Language.RUST -> RustHighlighter
        Language.ASM -> AsmHighlighter
    }
}
