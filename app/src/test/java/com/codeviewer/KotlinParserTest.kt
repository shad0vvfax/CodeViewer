package com.codeviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KotlinParserTest {

    @Test
    fun classWithPrimaryCtorPropsAndMethods() {
        val src = """
            package acme.app

            class Widget(val label: String, var count: Int = 0) {
                fun bump(delta: Int): Int {
                    count += delta
                    return count
                }

                fun reset() {
                    count = 0
                }
            }
        """.trimIndent()
        val r = KotlinParser.parse(src)
        val widget = r.types.first { it.name == "Widget" }
        assertEquals("Class", widget.kind)
        assertEquals("acme.app.Widget", widget.qualifiedName)
        val kinds = widget.members.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $kinds", kinds.contains("Property:label"))
        assertTrue("got $kinds", kinds.contains("Property:count"))
        assertTrue("got $kinds", kinds.contains("Function:bump"))
        assertTrue("got $kinds", kinds.contains("Function:reset"))
    }

    @Test
    fun topLevelFunctionsAndProperties() {
        val src = """
            package util

            const val MAX = 42

            fun greet(name: String) = "Hello, ${'$'}name"

            fun main() {
                println(greet("world"))
            }
        """.trimIndent()
        val r = KotlinParser.parse(src)
        val names = r.fileLevel.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $names", names.contains("Property:MAX"))
        assertTrue("got $names", names.contains("Function:greet"))
        assertTrue("got $names", names.contains("Function:main"))
    }

    @Test
    fun dataClassSealedAndObject() {
        val src = """
            package model

            sealed class Result<out T> {
                data class Ok<T>(val value: T) : Result<T>()
                data class Err(val message: String) : Result<Nothing>()
                object Pending : Result<Nothing>()
            }
        """.trimIndent()
        val r = KotlinParser.parse(src)
        val byName = r.types.associate { it.name to it.kind }
        assertEquals("SealedClass", byName["Result"])
        assertEquals("DataClass", byName["Ok"])
        assertEquals("DataClass", byName["Err"])
        assertEquals("Object", byName["Pending"])
    }

    @Test
    fun enumValuesStopAtSemicolon() {
        val src = """
            package x

            enum class Severity(val code: Int) {
                INFO(0),
                WARNING(5),
                ERROR(10),
                CRITICAL(100);

                fun describe(): String = name
            }
        """.trimIndent()
        val r = KotlinParser.parse(src)
        val sev = r.types.first { it.name == "Severity" }
        assertEquals("Enum", sev.kind)
        val values = sev.members.filter { it.kind == "EnumValue" }.map { it.name }
        assertTrue("got $values", values.containsAll(listOf("INFO", "WARNING", "ERROR", "CRITICAL")))
        assertTrue(sev.members.any { it.kind == "Function" && it.name == "describe" })
    }

    @Test
    fun companionObjectAndNestedTypes() {
        val src = """
            package nested

            class Outer {
                companion object {
                    const val HI = "hi"
                    fun of(): Outer = Outer()
                }

                class Inner {
                    fun ping() { }
                }

                interface Listener {
                    fun onEvent(e: String)
                }
            }
        """.trimIndent()
        val r = KotlinParser.parse(src)
        val quals = r.types.map { it.qualifiedName to it.kind }.toSet()
        assertTrue("got $quals", quals.contains("nested.Outer" to "Class"))
        assertTrue("got $quals", quals.contains("nested.Outer.Companion" to "CompanionObject"))
        assertTrue("got $quals", quals.contains("nested.Outer.Inner" to "Class"))
        assertTrue("got $quals", quals.contains("nested.Outer.Listener" to "Interface"))
    }

    @Test
    fun expressionBodyFunctionsDoNotEatNextMembers() {
        val src = """
            package q

            class A {
                fun id(x: Int): Int = x
                fun double(x: Int) = x * 2
                fun triple(x: Int): Int = x * 3
                fun named(): String {
                    return "ok"
                }
            }
        """.trimIndent()
        val r = KotlinParser.parse(src)
        val a = r.types.first { it.name == "A" }
        val names = a.members.map { it.name }.toSet()
        assertTrue("got $names", names.containsAll(listOf("id", "double", "triple", "named")))
    }

    @Test
    fun nestedBlockCommentsAreSkipped() {
        val src = """
            package c

            /* outer /* inner { } */ still comment */
            class Z {
                fun f() { }
                fun g() { }
            }
        """.trimIndent()
        val r = KotlinParser.parse(src)
        val z = r.types.first { it.name == "Z" }
        val names = z.members.map { it.name }.toSet()
        assertTrue(names.containsAll(listOf("f", "g")))
    }
}
