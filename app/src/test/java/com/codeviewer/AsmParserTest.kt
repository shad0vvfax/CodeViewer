package com.codeviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AsmParserTest {

    @Test
    fun nasmSectionsAndLabels() {
        val src = """
            BITS 64
            DEFAULT REL

            section .data
                msg:     db "Hello, World!", 10
                msg_len equ ${'$'} - msg

            section .text
            global _start

            _start:
                mov rax, 1
                syscall
                ret

            helper:
                ret
        """.trimIndent()
        val r = AsmParser.parse(src)
        val secs = r.types.map { "${it.kind}:${it.name}" }
        assertTrue("expected .data section, got $secs", "Section:.data" in secs)
        assertTrue("expected .text section, got $secs", "Section:.text" in secs)

        val data = r.types.first { it.name == ".data" }
        val dataMembers = data.members.map { "${it.kind}:${it.name}" }
        assertTrue("expected Data:msg or Label:msg in .data, got $dataMembers",
            dataMembers.any { it == "Data:msg" || it == "Label:msg" })
        assertTrue("expected Equ:msg_len in .data, got $dataMembers",
            "Equ:msg_len" in dataMembers)

        val text = r.types.first { it.name == ".text" }
        val textMembers = text.members.map { it.kind + ":" + it.name }
        assertTrue("expected Label:_start in .text, got $textMembers", "Label:_start" in textMembers)
        assertTrue("expected Label:helper in .text, got $textMembers", "Label:helper" in textMembers)
    }

    @Test
    fun masmProceduresAndSections() {
        val src = """
            .386
            .model flat, stdcall
            option casemap:none

            .data
                msg BYTE "hi", 0
                CONST_ONE equ 1

            .code
            myproc PROC
                mov eax, 1
                ret
            myproc ENDP

            main PROC
                call myproc
                ret
            main ENDP

            END
        """.trimIndent()
        val r = AsmParser.parse(src)
        val secs = r.types.map { it.name }
        assertTrue("expected .DATA, got $secs", ".DATA" in secs)
        assertTrue("expected .CODE, got $secs", ".CODE" in secs)

        val data = r.types.first { it.name == ".DATA" }
        val dataKinds = data.members.map { "${it.kind}:${it.name}" }
        assertTrue("expected Data:msg in .DATA, got $dataKinds", "Data:msg" in dataKinds)
        assertTrue("expected Equ:CONST_ONE in .DATA, got $dataKinds", "Equ:CONST_ONE" in dataKinds)

        val code = r.types.first { it.name == ".CODE" }
        val codeKinds = code.members.map { "${it.kind}:${it.name}" }
        assertEquals(listOf("Procedure:myproc", "Procedure:main"), codeKinds)
    }

    @Test
    fun nasmLocalLabelsAreSkipped() {
        val src = """
            section .text
            main:
                mov ecx, 3
            .loop:
                dec ecx
                jnz .loop
                ret
        """.trimIndent()
        val text = AsmParser.parse(src).types.first()
        val names = text.members.map { it.name }
        assertTrue("main should be captured, got $names", "main" in names)
        assertTrue(".loop is local and must be skipped, got $names", ".loop" !in names)
    }

    @Test
    fun nasmMacrosAndStructs() {
        val src = """
            section .data

            %macro FOO 1
                mov rax, %1
            %endmacro

            struc box
                .w: resq 1
                .h: resq 1
            endstruc

            section .text
            entry:
                ret
        """.trimIndent()
        val r = AsmParser.parse(src)
        val data = r.types.first { it.name == ".data" }
        val kinds = data.members.map { it.kind + ":" + it.name }
        assertTrue("expected Macro:FOO in .data, got $kinds", "Macro:FOO" in kinds)
        assertTrue("expected Struct:box in .data, got $kinds", "Struct:box" in kinds)
        // Struct's inner .w / .h must not leak as labels in the enclosing section.
        assertTrue("expected no .w / .h leaked into section, got $kinds",
            data.members.none { it.name == ".w" || it.name == ".h" })
        // And a member declared after the struct closes should still show.
        val text = r.types.first { it.name == ".text" }
        assertTrue("expected Label:entry after struct closes",
            text.members.any { it.name == "entry" })
    }

    @Test
    fun commentsAndStringsRespected() {
        val src = """
            section .data
            greet: db "hello ; not a comment", 0
            ; this is a comment
            after: db 0
        """.trimIndent()
        val data = AsmParser.parse(src).types.first()
        val names = data.members.map { it.name }
        assertTrue("greet should be captured, got $names", "greet" in names)
        assertTrue("after should be captured, got $names", "after" in names)
    }

    @Test
    fun masmAssignConstants() {
        val src = """
            .const
            PI = 3141
            SIZE = 4096
            .code
            do_it PROC
                ret
            do_it ENDP
        """.trimIndent()
        val r = AsmParser.parse(src)
        val consts = r.types.first { it.name == ".CONST" }
        val kinds = consts.members.map { it.kind + ":" + it.name }
        assertTrue("expected Equ:PI, got $kinds", "Equ:PI" in kinds)
        assertTrue("expected Equ:SIZE, got $kinds", "Equ:SIZE" in kinds)
    }
}
