package com.codeviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsharpParserTest {

    @Test
    fun classWithMethodsAndAutoProperties() {
        val src = """
            using System;

            namespace Acme.App
            {
                public class Widget
                {
                    private int _count = 0;

                    public Widget()
                    {
                        _count = 1;
                    }

                    public int Bump(int delta)
                    {
                        _count += delta;
                        return _count;
                    }

                    public int Count { get; set; }
                    public string Label { get; init; } = "";
                }
            }
        """.trimIndent()
        val r = CsharpParser.parse(src)
        val names = r.types.map { it.qualifiedName + ":" + it.kind }
        assertTrue("expected Widget in $names", names.contains("Acme.App.Widget:Class"))
        val widget = r.types.first { it.name == "Widget" }
        val kinds = widget.members.map { it.kind + ":" + it.name }.toSet()
        assertTrue(kinds.contains("Field:_count"))
        assertTrue(kinds.contains("Constructor:Widget"))
        assertTrue(kinds.contains("Method:Bump"))
        assertTrue(kinds.contains("Property:Count"))
        assertTrue(kinds.contains("Property:Label"))
    }

    @Test
    fun fileScopedNamespaceAndNestedTypes() {
        val src = """
            namespace Acme.Nested;

            public sealed class Outer
            {
                public class Inner
                {
                    public void Ping() { }
                }

                public struct Box { public int X; }
            }
        """.trimIndent()
        val r = CsharpParser.parse(src)
        val quals = r.types.map { it.qualifiedName }
        assertTrue(quals.contains("Acme.Nested.Outer"))
        assertTrue(quals.contains("Acme.Nested.Outer.Inner"))
        assertTrue(quals.contains("Acme.Nested.Outer.Box"))
    }

    @Test
    fun enumValues() {
        val src = """
            namespace X;

            public enum Severity
            {
                Info,
                Warning = 5,
                Error,
                Critical
            }
        """.trimIndent()
        val r = CsharpParser.parse(src)
        val prio = r.types.first { it.name == "Severity" }
        val names = prio.members.map { it.name }
        assertEquals(listOf("Info", "Warning", "Error", "Critical"), names)
    }

    @Test
    fun localVariablesAreNotFields() {
        val src = """
            public class C
            {
                public void M()
                {
                    int x = 1;
                    const int Y = 2;
                    var z = 3;
                }

                public int Real;
            }
        """.trimIndent()
        val c = CsharpParser.parse(src).types.first()
        val fieldNames = c.members.filter { it.kind == "Field" }.map { it.name }.toSet()
        assertTrue("x/Y/z must not be fields, got $fieldNames", "x" !in fieldNames && "Y" !in fieldNames && "z" !in fieldNames)
        assertTrue("Real should be a field, got $fieldNames", "Real" in fieldNames)
    }

    @Test
    fun singleLineConstructorAndMethodBodies() {
        val src = """
            public class Shape
            {
                protected string _name;
                public Shape(string name) { _name = name; }
                public int Zero() { return 0; }
            }
        """.trimIndent()
        val c = CsharpParser.parse(src).types.first()
        val kinds = c.members.map { it.kind + ":" + it.name }
        assertTrue("expected Constructor:Shape in $kinds", "Constructor:Shape" in kinds)
        assertTrue("expected Method:Zero in $kinds", "Method:Zero" in kinds)
    }

    @Test
    fun expressionBodiedMethodAndProperty() {
        val src = """
            public class C
            {
                public int Squared(int x) => x * x;
                public string Name => "hi";
            }
        """.trimIndent()
        val c = CsharpParser.parse(src).types.first()
        val names = c.members.map { it.kind + ":" + it.name }
        assertTrue("expected Method:Squared, got $names", "Method:Squared" in names)
        assertTrue("expected Property:Name, got $names", "Property:Name" in names)
    }

    @Test
    fun recordWithPrimaryConstructorNoBody() {
        val src = """
            namespace X;
            public record Point(int X, int Y);
            public class After { }
        """.trimIndent()
        val r = CsharpParser.parse(src)
        val kinds = r.types.map { "${it.kind}:${it.name}" }
        assertTrue("expected Record:Point in $kinds", "Record:Point" in kinds)
        // After must still be seen — Point's `;` must have closed its
        // pending scope.
        assertTrue("expected Class:After in $kinds", "Class:After" in kinds)
    }

    @Test
    fun bracesInsideStringsAndCommentsIgnored() {
        val src = """
            public class C
            {
                public void M()
                {
                    var s = "{ not a real brace }";
                    /* neither {is} this */
                    // and // this
                    var x = 1;
                }
                public int After;
            }
        """.trimIndent()
        val c = CsharpParser.parse(src).types.first()
        val kinds = c.members.map { it.kind + ":" + it.name }.toSet()
        assertTrue("expected Method:M and Field:After, got $kinds", "Method:M" in kinds && "Field:After" in kinds)
        assertTrue("x should not be a field, got $kinds", c.members.none { it.kind == "Field" && it.name == "x" })
    }
}
