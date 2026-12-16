package com.codeviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PythonParserTest {

    @Test
    fun classWithMethodsAndTopLevelFunction() {
        val src = """
            import os

            def greet(name: str) -> str:
                return f"hello, {name}"

            class Widget:
                def __init__(self, label: str):
                    self.label = label
                    self.count = 0

                def bump(self, delta: int) -> int:
                    self.count += delta
                    return self.count
        """.trimIndent()
        val r = PythonParser.parse(src)
        val w = r.types.first { it.name == "Widget" }
        assertEquals("Class", w.kind)
        val methods = w.members.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $methods", methods.contains("Method:__init__"))
        assertTrue("got $methods", methods.contains("Method:bump"))
        val files = r.fileLevel.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $files", files.contains("Function:greet"))
    }

    @Test
    fun decoratorsAttachToFollowingDef() {
        val src = """
            class C:
                @staticmethod
                def s():
                    pass

                @classmethod
                def c(cls):
                    pass

                @property
                def value(self):
                    return 0
        """.trimIndent()
        val r = PythonParser.parse(src)
        val c = r.types.first { it.name == "C" }
        val byName = c.members.associate { it.name to it.signature }
        assertTrue("got ${byName.keys}", byName.containsKey("s"))
        assertTrue("got $byName", byName["s"]!!.startsWith("@staticmethod"))
        assertTrue("got $byName", byName["c"]!!.startsWith("@classmethod"))
        assertTrue("got $byName", byName["value"]!!.startsWith("@property"))
    }

    @Test
    fun asyncFunctionAndAsyncMethod() {
        val src = """
            async def fetch(url: str) -> bytes:
                return b""

            class Client:
                async def get(self, url: str) -> bytes:
                    return b""
        """.trimIndent()
        val r = PythonParser.parse(src)
        val files = r.fileLevel.associate { it.name to it.kind }
        assertEquals("AsyncFunction", files["fetch"])
        val client = r.types.first { it.name == "Client" }
        val members = client.members.associate { it.name to it.kind }
        assertEquals("AsyncMethod", members["get"])
    }

    @Test
    fun nestedClassIsSeparateType() {
        val src = """
            class Outer:
                class Inner:
                    def ping(self):
                        pass

                def outer_method(self):
                    pass
        """.trimIndent()
        val r = PythonParser.parse(src)
        val quals = r.types.map { it.qualifiedName }.toSet()
        assertTrue("got $quals", quals.contains("Outer"))
        assertTrue("got $quals", quals.contains("Outer.Inner"))
        val inner = r.types.first { it.qualifiedName == "Outer.Inner" }
        assertTrue(inner.members.any { it.name == "ping" })
        val outer = r.types.first { it.name == "Outer" }
        assertTrue(outer.members.any { it.name == "outer_method" })
    }

    @Test
    fun ignoresCodeInsideTripleQuotedStrings() {
        val src = """
            def f():
                '''
                class FakeClass:
                    def fake(self): pass
                '''
                return 1

            class RealClass:
                def real(self):
                    pass
        """.trimIndent()
        val r = PythonParser.parse(src)
        // Only RealClass should be registered - FakeClass sits inside
        // a docstring and must be ignored.
        val names = r.types.map { it.name }.toSet()
        assertEquals(setOf("RealClass"), names)
    }

    @Test
    fun indentExitClosesTheClass() {
        // A top-level `def` after a class body must become a Function,
        // not a Method: the indent returned to column 0.
        val src = """
            class A:
                def a(self):
                    pass

            def top_level():
                return 1
        """.trimIndent()
        val r = PythonParser.parse(src)
        val files = r.fileLevel.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $files", files.contains("Function:top_level"))
        val a = r.types.first { it.name == "A" }
        assertTrue(a.members.any { it.name == "a" })
    }
}
