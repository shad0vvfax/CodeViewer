package com.codeviewer

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * Syntax colouriser for x86 / x86-64 assembly in Intel syntax (MASM and
 * NASM). Uses the same VS-inspired palette as the other languages:
 * blue for keywords (mnemonics, directives), teal for types (registers,
 * size specifiers), brick for strings, green for comments, muted for
 * preprocessor lines, green for numbers.
 *
 * The mnemonic list is a reasonable cross section - not exhaustive; unknown
 * words are simply left in the default colour so the file is still readable.
 */
object AsmHighlighter : Highlighter {

    // A cross section of common x86/x64 mnemonics. Not exhaustive - the
    // goal is to make the majority of a real file readable; unrecognised
    // instructions still show, they just render in the default colour.
    private val MNEMONICS = setOf(
        // data movement
        "mov","movsx","movsxd","movzx","xchg","bswap","xadd","cmpxchg","cmpxchg8b","cmpxchg16b",
        "lea","push","pop","pusha","popa","pushad","popad","pushf","popf","pushfd","popfd","pushfq","popfq",
        "in","out","ins","outs","insb","insw","insd","outsb","outsw","outsd",
        // arithmetic
        "add","adc","sub","sbb","imul","mul","idiv","div","inc","dec","neg","cmp",
        "and","or","xor","not","test","shl","shr","sal","sar","rol","ror","rcl","rcr",
        "bt","bts","btr","btc","bsf","bsr","popcnt","lzcnt","tzcnt","andn","bextr","blsi","blsmsk","blsr",
        // control flow
        "jmp","je","jne","jz","jnz","jg","jge","jl","jle","ja","jae","jb","jbe","jc","jnc","jo","jno","js","jns",
        "jp","jnp","jpe","jpo","jcxz","jecxz","jrcxz","loop","loope","loopne","loopz","loopnz",
        "call","ret","retn","retf","iret","iretd","iretq","enter","leave","int","into","syscall","sysret","sysenter","sysexit",
        // string / rep
        "movs","movsb","movsw","movsd","movsq","cmps","cmpsb","cmpsw","cmpsd","cmpsq",
        "scas","scasb","scasw","scasd","scasq","lods","lodsb","lodsw","lodsd","lodsq",
        "stos","stosb","stosw","stosd","stosq","rep","repe","repne","repz","repnz",
        // flags & system
        "clc","stc","cli","sti","cld","std","cmc","clac","stac","hlt","nop","wait","fwait","lock","pause",
        "ud2","cpuid","rdtsc","rdtscp","rdmsr","wrmsr","rdpmc","xgetbv","xsetbv","invlpg","invpcid","wbinvd","invd",
        "fxsave","fxrstor","xsave","xrstor","monitor","mwait",
        // conditional moves / set
        "cmove","cmovne","cmovz","cmovnz","cmovg","cmovge","cmovl","cmovle","cmova","cmovae","cmovb","cmovbe",
        "cmovc","cmovnc","cmovs","cmovns","cmovo","cmovno","cmovp","cmovnp","cmovpe","cmovpo",
        "sete","setne","setz","setnz","setg","setge","setl","setle","seta","setae","setb","setbe",
        "setc","setnc","sets","setns","seto","setno","setp","setnp",
        // fpu / sse (representative)
        "fld","fst","fstp","fadd","fsub","fmul","fdiv","fsqrt","fsin","fcos","fabs","fchs",
        "movaps","movups","movapd","movupd","movd","movq","addps","addpd","subps","subpd","mulps","mulpd","divps","divpd",
        "shufps","shufpd","cvtsi2ss","cvtsi2sd","cvtss2si","cvtsd2si","cvtps2pd","cvtpd2ps",
        "pxor","pand","por","pcmpeqb","pcmpeqw","pcmpeqd","pcmpeqq","pshufb","pshufd","pshuflw","pshufhw",
        // avx
        "vmovaps","vmovups","vaddps","vsubps","vmulps","vdivps","vxorps","vpxor","vpand","vpor",
        "vpshufb","vpshufd","vbroadcastss","vbroadcastsd","vinsertf128","vextractf128","vzeroupper","vzeroall",
        // misc
        "endbr32","endbr64","prefetch","prefetchw","prefetchnta","prefetcht0","prefetcht1","prefetcht2"
    )

    // MASM + NASM directives and preprocessor keywords (letter case
    // usually varies by dialect; we match case-insensitively via lowercasing).
    private val DIRECTIVES = setOf(
        // NASM
        "section","segment","bits","default","global","extern","common","cpu","use16","use32","use64",
        "absolute","group","alias","export","import","org","incbin","warning","list","nolist",
        // MASM
        "code","data","const","bss","stack","fardata","model","proc","endp","macro","endm","struct","struc",
        "ends","union","record","end","assume","option","includelib","include","invoke","public","extrn","externdef",
        "casemap","for","goto","local","purge","textequ","comm","typedef","proto","if","ifdef","ifndef","ifb","ifnb",
        "ifidn","ifidni","ifdif","ifdifi","ife","ifnb","elseif","else","endif","while","repeat","until","break","continue",
        // shared
        "equ","times","align","alignb","label"
    )

    // Size / type keywords, plus register names via a regex.
    private val TYPE_WORDS = setOf(
        "byte","word","dword","qword","tbyte","real4","real8","real10",
        "oword","xmmword","ymmword","zmmword","ptr","short","near","far","near32","far32",
        "db","dw","dd","dq","dt","dp","do","dy","dz","resb","resw","resd","resq","rest","resp","reso","resy","resz"
    )

    // Register names as a compact regex - captures general purpose 8/16/32/64,
    // extended r8..r15 with size suffixes, segment, control/debug, and vector
    // registers xmm/ymm/zmm/mm/st.
    private val REGISTER_RE = Regex(
        """(?i)\b(?:r(?:ax|bx|cx|dx|si|di|bp|sp|ip|flags)|e(?:ax|bx|cx|dx|si|di|bp|sp|ip|flags)|(?:ax|bx|cx|dx|si|di|bp|sp|ip|flags)|[abcd][hl]|(?:sp|bp|si|di)l|r(?:1[0-5]|[89])[bwd]?|[cdefgs]s|cr[0-9]|dr[0-7]|(?:xmm|ymm|zmm)(?:3[01]|[12][0-9]|[0-9])|mm[0-7]|st\(?[0-7]\)?)\b"""
    )

    private val NUMBER_RE = Regex(
        """(?i)\b(?:0x[0-9a-f_]+|0b[01_]+|0o?[0-7]+|[0-9][0-9_]*(?:\.[0-9_]+)?(?:[ep][+-]?[0-9]+)?[hqbody]?)\b"""
    )
    private val WORD_RE = Regex("""[A-Za-z_.@$?][\w.@$?]*""")

    override fun highlight(text: CharSequence, palette: Palette): Spannable {
        val out = SpannableString(text)
        val src = text.toString()
        val n = src.length

        // Comments (both dialects use ;) and strings.
        var i = 0
        while (i < n) {
            val c = src[i]
            when {
                c == ';' -> {
                    val end = src.indexOf('\n', i).let { if (it < 0) n else it }
                    paint(out, i, end, palette.comment)
                    i = end
                }
                c == '"' -> {
                    var j = i + 1
                    while (j < n && src[j] != '"' && src[j] != '\n') j++
                    if (j < n && src[j] == '"') j++
                    paint(out, i, j, palette.string)
                    i = j
                }
                c == '\'' -> {
                    var j = i + 1
                    while (j < n && src[j] != '\'' && src[j] != '\n') j++
                    if (j < n && src[j] == '\'') j++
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

        for (m in REGISTER_RE.findAll(src)) {
            val s = m.range.first
            if (isInSpan(out, s, palette.string) || isInSpan(out, s, palette.comment)) continue
            paint(out, s, m.range.last + 1, palette.type)
        }

        for (m in WORD_RE.findAll(src)) {
            val start = m.range.first
            if (isInSpan(out, start, palette.string) ||
                isInSpan(out, start, palette.comment) ||
                isInSpan(out, start, palette.type)) continue
            val word = m.value
            val lc = word.lowercase()
            when {
                lc in MNEMONICS -> paint(out, start, m.range.last + 1, palette.keyword)
                lc in DIRECTIVES -> paint(out, start, m.range.last + 1, palette.keyword)
                lc in TYPE_WORDS -> paint(out, start, m.range.last + 1, palette.type)
                word.startsWith('%') -> paint(out, start, m.range.last + 1, palette.preproc)
            }
        }

        // NASM preprocessor lines (%include, %define, %macro, etc.) -
        // colour the whole leading token as preproc for visual weight.
        val preprocRe = Regex("""(?m)^[ \t]*%[A-Za-z_][\w]*""")
        for (m in preprocRe.findAll(src)) {
            val s = m.range.first
            if (isInSpan(out, s, palette.string) || isInSpan(out, s, palette.comment)) continue
            paint(out, s, m.range.last + 1, palette.preproc)
        }

        return out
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
