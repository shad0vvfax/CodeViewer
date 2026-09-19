package com.codeviewer

/**
 * Structural parser for x86 / x86-64 assembly in Intel syntax, covering
 * both MASM and NASM dialects. Assembly has no nested types, so the
 * outline is one level deep:
 *
 *   Types dropdown   -> sections / segments (a synthetic "(File)"
 *                       type is used when the source declares none)
 *   Members dropdown -> procs (MASM PROC), non-local labels, macros,
 *                       structs, data definitions (db/dw/dd/...) and
 *                       named constants (EQU, %define, =).
 *
 * Local labels (NASM `.foo`) and compiler-generated labels (MASM `@@:`,
 * `@name`) are excluded so the dropdown stays useful on real files.
 */
object AsmParser : CodeParser {

    // ---- section / segment ------------------------------------------------

    private val NASM_SECTION = Regex(
        """^\s*(?:section|segment)\s+([.\w"@$?]+)""",
        RegexOption.IGNORE_CASE,
    )
    // Microsoft MASM's simplified-segment shortcuts: .CODE, .DATA, .CONST,
    // .BSS, .STACK, .DATA?, .FARDATA, .FARDATA?
    private val MASM_SECTION_MACRO = Regex(
        """^\s*(\.code|\.data\??|\.const|\.bss|\.stack|\.fardata\??)\b""",
        RegexOption.IGNORE_CASE
    )
    // `NAME SEGMENT [attrs]` / `NAME ENDS`
    private val MASM_SEGMENT_BEGIN = Regex(
        """^\s*(\w+)\s+SEGMENT\b""",
        RegexOption.IGNORE_CASE
    )

    // ---- procs (MASM only) -----------------------------------------------

    private val MASM_PROC_BEGIN = Regex(
        """^\s*(\w+)\s+PROC\b""",
        RegexOption.IGNORE_CASE
    )
    private val MASM_PROC_END = Regex(
        """^\s*(\w+)\s+ENDP\s*$""",
        RegexOption.IGNORE_CASE
    )

    // ---- macros ----------------------------------------------------------

    private val MASM_MACRO_BEGIN = Regex(
        """^\s*(\w+)\s+MACRO\b""",
        RegexOption.IGNORE_CASE
    )
    private val MASM_MACRO_END = Regex("""^\s*ENDM\b""", RegexOption.IGNORE_CASE)
    private val NASM_MACRO_BEGIN = Regex(
        """^\s*%i?macro\s+(\w+)""",
        RegexOption.IGNORE_CASE
    )
    private val NASM_MACRO_END = Regex("""^\s*%endm(?:acro)?\b""", RegexOption.IGNORE_CASE)

    // ---- structs ---------------------------------------------------------

    // MASM: `NAME STRUC` or `NAME STRUCT` open; closer is `NAME ENDS`
    // (same closer as SEGMENT).
    private val MASM_STRUCT_BEGIN = Regex(
        """^\s*(\w+)\s+STRUCT?\b""",
        RegexOption.IGNORE_CASE
    )
    private val MASM_ENDS = Regex(
        """^\s*(\w+)\s+ENDS\s*$""",
        RegexOption.IGNORE_CASE
    )
    // NASM: `struc NAME` ... `endstruc`
    private val NASM_STRUC_BEGIN = Regex(
        """^\s*struc\s+(\w+)""",
        RegexOption.IGNORE_CASE
    )
    private val NASM_STRUC_END = Regex(
        """^\s*endstruc\b""",
        RegexOption.IGNORE_CASE
    )

    // ---- labels ----------------------------------------------------------

    // A label is an identifier followed by `:`. `:=` and `::` (MASM
    // proc-scope operator) are not labels, hence the negative lookahead.
    private val LABEL = Regex(
        """^\s*([A-Za-z_.@$?][\w.@$?]*):(?![:=])"""
    )

    // ---- data definitions ------------------------------------------------

    // `name db 1,2,3`, `name resq 8`, `name times 16 db 0`, etc.
    private val DATA_DEF = Regex(
        """^\s*([A-Za-z_.@$?][\w.@$?]*)\s+(?:times\s+\S+\s+)?(db|dw|dd|dq|dt|dp|do|dy|dz|resb|resw|resd|resq|rest|resp|reso|resy|resz|byte|word|dword|qword|tbyte|real4|real8|real10|oword|xmmword|ymmword|zmmword)\b""",
        RegexOption.IGNORE_CASE
    )

    // ---- named constants -------------------------------------------------

    private val EQU_DEF = Regex(
        """^\s*([A-Za-z_.@$?][\w.@$?]*)\s+equ\b""",
        RegexOption.IGNORE_CASE
    )
    // MASM's plain-assignment constant: `NAME = expr`. Careful not to
    // catch statements with `==` or `<=`.
    private val MASM_ASSIGN = Regex(
        """^\s*([A-Za-z_.@$?][\w.@$?]*)\s*=(?!=)\s*\S"""
    )
    private val NASM_DEFINE = Regex(
        """^\s*%i?define\s+(\w+)""",
        RegexOption.IGNORE_CASE
    )

    override fun parse(source: String): ParseResult {
        val lines = source.split('\n')

        val sections = mutableListOf<SectionBuilder>()
        var current: SectionBuilder? = null

        var macroDepth = 0
        var structDepth = 0
        var openStructName: String? = null
        var openSegmentName: String? = null

        fun ensureSection(): SectionBuilder {
            var c = current
            if (c == null) {
                c = SectionBuilder("Section", "(default)", 0)
                sections += c
                current = c
            }
            return c
        }

        for ((i, raw) in lines.withIndex()) {
            val line = stripComment(raw)
            if (line.isBlank()) continue

            // -------- section / segment (only outside macros/structs) --------
            if ((macroDepth == 0) && (structDepth == 0)) {
                val nsec = NASM_SECTION.find(line)
                if (nsec != null) {
                    val name = nsec.groupValues[1].trim('"')
                    val sec = SectionBuilder("Section", name, i)
                    sections += sec; current = sec
                    continue
                }
                val msec = MASM_SECTION_MACRO.find(line)
                if (msec != null) {
                    val name = msec.groupValues[1].uppercase()
                    val sec = SectionBuilder("Section", name, i)
                    sections += sec; current = sec
                    continue
                }
                val segBegin = MASM_SEGMENT_BEGIN.find(line)
                if (segBegin != null) {
                    val name = segBegin.groupValues[1]
                    val sec = SectionBuilder("Segment", name, i)
                    sections += sec; current = sec
                    openSegmentName = name
                    continue
                }
            }

            // -------- struct begin (before we get to ENDS, so ENDS closes it) --------
            if (macroDepth == 0) {
                val nasmStruc = NASM_STRUC_BEGIN.find(line)
                if (nasmStruc != null) {
                    val name = nasmStruc.groupValues[1]
                    ensureSection().members += MemberNode("Struct", name, "struc $name", i)
                    structDepth++; openStructName = name
                    continue
                }
                val masmStruc = MASM_STRUCT_BEGIN.find(line)
                if (masmStruc != null) {
                    // Disambiguate STRUC / STRUCT from SEGMENT / MACRO which
                    // share the "NAME KEYWORD" shape. We already handled
                    // SEGMENT above; only accept when the second word is
                    // STRUC/STRUCT.
                    val name = masmStruc.groupValues[1]
                    val kw = line.trim().substringAfter(name).trim().substringBefore(' ').uppercase()
                    if (kw == "STRUC" || kw == "STRUCT") {
                        ensureSection().members += MemberNode("Struct", name, "$name $kw", i)
                        structDepth++; openStructName = name
                        continue
                    }
                }
                if (NASM_STRUC_END.containsMatchIn(line)) {
                    if (structDepth > 0) { structDepth--; openStructName = null }
                    continue
                }
            }

            // -------- ENDS: closes an open struct (name-matched) --------
            val ends = MASM_ENDS.find(line)
            if (ends != null) {
                if (structDepth > 0 && (openStructName == null || ends.groupValues[1] == openStructName)) {
                    structDepth--; openStructName = null
                    continue
                }
                if (openSegmentName != null && ends.groupValues[1] == openSegmentName) {
                    openSegmentName = null
                    continue
                }
                // Fall through - not our ENDS, drop it silently.
            }

            // -------- macros --------
            if (structDepth == 0) {
                val masmMacro = MASM_MACRO_BEGIN.find(line)
                if (masmMacro != null) {
                    if (macroDepth == 0) {
                        ensureSection().members += MemberNode(
                            "Macro", masmMacro.groupValues[1], "${masmMacro.groupValues[1]} MACRO", i
                        )
                    }
                    macroDepth++
                    continue
                }
                val nasmMacro = NASM_MACRO_BEGIN.find(line)
                if (nasmMacro != null) {
                    if (macroDepth == 0) {
                        ensureSection().members += MemberNode(
                            "Macro", nasmMacro.groupValues[1], "%macro ${nasmMacro.groupValues[1]}", i
                        )
                    }
                    macroDepth++
                    continue
                }
                if (MASM_MACRO_END.containsMatchIn(line) || NASM_MACRO_END.containsMatchIn(line)) {
                    if (macroDepth > 0) macroDepth--
                    continue
                }
            }

            if (macroDepth > 0 || structDepth > 0) continue

            // -------- PROC / ENDP (MASM) --------
            val procBegin = MASM_PROC_BEGIN.find(line)
            if (procBegin != null) {
                val name = procBegin.groupValues[1]
                ensureSection().members += MemberNode("Procedure", name, "$name PROC", i)
                continue
            }
            if (MASM_PROC_END.containsMatchIn(line)) continue

            // -------- named constants --------
            val equ = EQU_DEF.find(line)
            if (equ != null) {
                ensureSection().members += MemberNode("Equ", equ.groupValues[1], "${equ.groupValues[1]} equ", i)
                continue
            }
            val define = NASM_DEFINE.find(line)
            if (define != null) {
                ensureSection().members += MemberNode("Equ", define.groupValues[1], "%define ${define.groupValues[1]}", i)
                continue
            }
            val assign = MASM_ASSIGN.find(line)
            if (assign != null) {
                ensureSection().members += MemberNode("Equ", assign.groupValues[1], "${assign.groupValues[1]} =", i)
                continue
            }

            // -------- data definitions --------
            val data = DATA_DEF.find(line)
            if (data != null) {
                val name = data.groupValues[1]
                val size = data.groupValues[2].lowercase()
                ensureSection().members += MemberNode("Data", name, "$name $size", i)
                continue
            }

            // -------- labels --------
            val label = LABEL.find(line)
            if (label != null) {
                val name = label.groupValues[1]
                // Skip NASM local labels (`.name`), MASM compiler labels
                // (`@name`, `@@`) and anonymous NASM labels.
                if (!name.startsWith('.') && !name.startsWith('@') && name != "@@") {
                    ensureSection().members += MemberNode("Label", name, "$name:", i)
                }
            }
        }

        return ParseResult(sections.map { it.build() }, emptyList())
    }

    // ---- helpers ---------------------------------------------------------

    private fun stripComment(raw: String): String {
        // Both MASM and NASM use `;` for comments. Respect single- and
        // double-quoted strings so `db "a ; b"` doesn't lose its data.
        val sb = StringBuilder(raw.length)
        var i = 0
        var inSingle = false
        var inDouble = false
        while (i < raw.length) {
            val c = raw[i]
            when (c) {
                '\'' -> if (!inDouble) { inSingle = !inSingle; sb.append(c) } else sb.append(c)
                '"' -> if (!inSingle) { inDouble = !inDouble; sb.append(c) } else sb.append(c)
                ';' -> if (!inSingle && !inDouble) break else sb.append(c)
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    private class SectionBuilder(
        val kind: String,
        val name: String,
        val startLine: Int
    ) {
        val members = mutableListOf<MemberNode>()
        fun build(): TypeNode =
            TypeNode(kind, name, name, startLine, members.toList(), emptyList())
    }
}
