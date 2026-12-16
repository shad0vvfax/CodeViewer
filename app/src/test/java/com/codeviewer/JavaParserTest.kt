package com.codeviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JavaParserTest {

    @Test
    fun classWithConstructorMethodsAndFields() {
        val src = """
            package acme.app;

            public class Widget {
                private int count = 0;
                private final String label;

                public Widget(String label) {
                    this.label = label;
                }

                public int bump(int delta) {
                    count += delta;
                    return count;
                }

                protected static Widget empty() {
                    return new Widget("");
                }
            }
        """.trimIndent()
        val r = JavaParser.parse(src)
        val names = r.types.map { it.qualifiedName + ":" + it.kind }
        assertTrue("expected Widget in $names", names.contains("acme.app.Widget:Class"))
        val widget = r.types.first { it.name == "Widget" }
        val kinds = widget.members.map { it.kind + ":" + it.name }.toSet()
        assertTrue(kinds.contains("Field:count"))
        assertTrue(kinds.contains("Field:label"))
        assertTrue(kinds.contains("Constructor:Widget"))
        assertTrue(kinds.contains("Method:bump"))
        assertTrue(kinds.contains("Method:empty"))
    }

    @Test
    fun nestedTypesAndAnnotations() {
        val src = """
            package acme.nested;

            @SuppressWarnings("unchecked")
            public final class Outer {

                @Deprecated
                public static class Inner {
                    public void ping() { }
                }

                public interface Listener {
                    void onEvent(String event);
                }
            }
        """.trimIndent()
        val r = JavaParser.parse(src)
        val quals = r.types.map { it.qualifiedName }
        assertTrue(quals.contains("acme.nested.Outer"))
        assertTrue(quals.contains("acme.nested.Outer.Inner"))
        assertTrue(quals.contains("acme.nested.Outer.Listener"))
        val listener = r.types.first { it.name == "Listener" }
        assertTrue(listener.kind == "Interface")
        val inner = r.types.first { it.name == "Inner" }
        assertTrue(inner.members.any { it.kind == "Method" && it.name == "ping" })
    }

    @Test
    fun enumValuesStopAtSemicolon() {
        val src = """
            package x;

            public enum Severity {
                INFO,
                WARNING(5),
                ERROR,
                CRITICAL;

                private final int code;
                Severity() { this.code = 0; }
                Severity(int code) { this.code = code; }
                public int code() { return code; }
            }
        """.trimIndent()
        val r = JavaParser.parse(src)
        val sev = r.types.first { it.name == "Severity" }
        assertEquals("Enum", sev.kind)
        val values = sev.members.filter { it.kind == "EnumValue" }.map { it.name }
        assertTrue(values.containsAll(listOf("INFO", "WARNING", "ERROR", "CRITICAL")))
        assertTrue("expected a code() method, got ${sev.members}",
            sev.members.any { it.kind == "Method" && it.name == "code" })
    }

    @Test
    fun recordAndInterface() {
        val src = """
            package acme;

            public record Point(int x, int y) { }

            public interface Shape {
                double area();
                default double perimeter() { return 0; }
            }
        """.trimIndent()
        val r = JavaParser.parse(src)
        val kinds = r.types.map { it.name to it.kind }.toSet()
        assertTrue("got $kinds", kinds.contains("Point" to "Record"))
        assertTrue("got $kinds", kinds.contains("Shape" to "Interface"))
        val shape = r.types.first { it.name == "Shape" }
        val m = shape.members.map { it.name }.toSet()
        assertTrue(m.contains("area"))
        assertTrue(m.contains("perimeter"))
    }

    @Test
    fun ignoresBracesInsideStringsAndComments() {
        val src = """
            package q;
            public class A {
                public void f() {
                    String s = "}}}}";
                    /* } } } */
                    // }
                }
                public int g() { return 1; }
            }
        """.trimIndent()
        val r = JavaParser.parse(src)
        val a = r.types.first { it.name == "A" }
        val names = a.members.map { it.name }.toSet()
        assertTrue("expected both f and g, got $names", names.containsAll(listOf("f", "g")))
    }

    @Test
    fun genericMethodAndAnnotationType() {
        val src = """
            package g;

            @interface Marker { }

            public class Util {
                public static <T extends Comparable<T>> T max(T a, T b) {
                    return a.compareTo(b) > 0 ? a : b;
                }
            }
        """.trimIndent()
        val r = JavaParser.parse(src)
        val kinds = r.types.map { it.name to it.kind }.toSet()
        assertTrue("got $kinds", kinds.contains("Marker" to "Annotation"))
        assertTrue("got $kinds", kinds.contains("Util" to "Class"))
        val util = r.types.first { it.name == "Util" }
        assertTrue(util.members.any { it.kind == "Method" && it.name == "max" })
    }
}
