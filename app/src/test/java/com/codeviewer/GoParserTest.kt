package com.codeviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoParserTest {

    @Test
    fun structWithMethodsAndFields() {
        val src = """
            package widget

            type Widget struct {
                Name  string
                Count int
            }

            func NewWidget(name string) *Widget {
                return &Widget{Name: name}
            }

            func (w *Widget) Bump(delta int) int {
                w.Count += delta
                return w.Count
            }

            func (w Widget) Label() string {
                return w.Name
            }
        """.trimIndent()
        val r = GoParser.parse(src)
        val widget = r.types.first { it.name == "Widget" }
        assertEquals("Struct", widget.kind)
        assertEquals("widget.Widget", widget.qualifiedName)
        val kinds = widget.members.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $kinds", kinds.contains("Field:Name"))
        assertTrue("got $kinds", kinds.contains("Field:Count"))
        assertTrue("got $kinds", kinds.contains("Method:Bump"))
        assertTrue("got $kinds", kinds.contains("Method:Label"))
        val files = r.fileLevel.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $files", files.contains("Function:NewWidget"))
    }

    @Test
    fun interfaceMethodsAndTypeAlias() {
        val src = """
            package io

            type Reader interface {
                Read(p []byte) (n int, err error)
                Close() error
            }

            type Byte = byte
        """.trimIndent()
        val r = GoParser.parse(src)
        val reader = r.types.first { it.name == "Reader" }
        assertEquals("Interface", reader.kind)
        val names = reader.members.map { it.name }.toSet()
        assertTrue("got $names", names.containsAll(listOf("Read", "Close")))
        val byteAlias = r.types.first { it.name == "Byte" }
        assertEquals("Type", byteAlias.kind)
    }

    @Test
    fun topLevelFuncsVarsAndConsts() {
        val src = """
            package main

            const MaxItems = 100
            var defaultName = "anonymous"

            func main() {
                println("hello")
            }
        """.trimIndent()
        val r = GoParser.parse(src)
        val fls = r.fileLevel.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $fls", fls.contains("Function:main"))
        assertTrue("got $fls", fls.contains("Constant:MaxItems"))
        assertTrue("got $fls", fls.contains("Variable:defaultName"))
    }

    @Test
    fun methodDeclaredBeforeType() {
        // Methods can legally appear in any order in Go source; the
        // parser should still route them to the right type when the
        // `type` declaration comes later.
        val src = """
            package q

            func (w *Widget) Name() string { return "" }

            type Widget struct {
                name string
            }
        """.trimIndent()
        val r = GoParser.parse(src)
        val widget = r.types.first { it.name == "Widget" }
        assertTrue(widget.members.any { it.kind == "Method" && it.name == "Name" })
        assertTrue(widget.members.any { it.kind == "Field" && it.name == "name" })
    }

    @Test
    fun ignoresBracesInsideStringsAndComments() {
        val src = """
            package s

            type S struct {
                field string
            }

            func (s *S) F() { /* } } } */ _ = "}}" }
            func (s *S) G() {}
        """.trimIndent()
        val r = GoParser.parse(src)
        val s = r.types.first { it.name == "S" }
        val names = s.members.map { it.name }.toSet()
        assertTrue("got $names", names.containsAll(listOf("field", "F", "G")))
    }
}
