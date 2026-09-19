package com.codeviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VbParserTest {

    private val sample = """
        Imports System

        Namespace Acme.App

            Public Class Widget
                Private _count As Integer = 0

                Public Event Clicked(sender As Object, e As EventArgs)

                Public Sub New()
                    _count = 1
                End Sub

                Public Function Bump(ByVal delta As Integer) As Integer
                    _count += delta
                    Return _count
                End Function

                Public Property Count As Integer
                    Get
                        Return _count
                    End Get
                    Set(value As Integer)
                        _count = value
                    End Set
                End Property
            End Class

            Public Module Utilities
                Public Sub Log(msg As String)
                    Console.WriteLine(msg)
                End Sub
            End Module

            Public Enum Priority
                Low
                Normal = 5
                High
            End Enum
        End Namespace
    """.trimIndent()

    @Test
    fun findsAllTopLevelTypes() {
        val r = VbParser.parse(sample)
        val names = r.types.map { "${it.kind}:${it.qualifiedName}" }
        assertTrue(names.contains("Class:Acme.App.Widget"))
        assertTrue(names.contains("Module:Acme.App.Utilities"))
        assertTrue(names.contains("Enum:Acme.App.Priority"))
    }

    @Test
    fun findsMembersInsideClass() {
        val r = VbParser.parse(sample)
        val widget = r.types.first { it.name == "Widget" }
        val kinds = widget.members.map { it.kind + ":" + it.name }.toSet()
        assertTrue(kinds.contains("Field:_count"))
        assertTrue(kinds.contains("Event:Clicked"))
        assertTrue(kinds.contains("Constructor:New"))
        assertTrue(kinds.contains("Function:Bump"))
        assertTrue(kinds.contains("Property:Count"))
    }

    @Test
    fun findsEnumValues() {
        val r = VbParser.parse(sample)
        val prio = r.types.first { it.name == "Priority" }
        val names = prio.members.map { it.name }
        assertEquals(listOf("Low", "Normal", "High"), names)
    }

    @Test
    fun localDimIsNotAField() {
        val src = """
            Public Class C
                Public Sub M()
                    Dim x As Integer = 1
                End Sub
            End Class
        """.trimIndent()
        val c = VbParser.parse(src).types.first()
        assertTrue(c.members.none { it.kind == "Field" && it.name == "x" })
        assertTrue(c.members.any { it.kind == "Sub" && it.name == "M" })
    }

    @Test
    fun commentsAreIgnored() {
        val src = """
            ' Public Class Fake
            Public Class Real
            End Class
        """.trimIndent()
        val r = VbParser.parse(src)
        assertEquals(listOf("Real"), r.types.map { it.name })
    }

    @Test
    fun nestedTypesAreFlattenedForDropdown() {
        val src = """
            Public Class Outer
                Public Class Inner
                    Public Sub Ping()
                    End Sub
                End Class
            End Class
        """.trimIndent()
        val r = VbParser.parse(src)
        val names = r.types.map { it.qualifiedName }
        assertTrue(names.contains("Outer"))
        assertTrue(names.contains("Outer.Inner"))
    }

    @Test
    fun fieldWithoutDimKeyword() {
        val src = """
            Public Class C
                Private _count As Integer
                Public ReadOnly Name As String = "x"
                Public Shared Instance As C
            End Class
        """.trimIndent()
        val c = VbParser.parse(src).types.first()
        val fieldNames = c.members.filter { it.kind == "Field" }.map { it.name }.toSet()
        assertTrue("expected _count in $fieldNames", "_count" in fieldNames)
        assertTrue("expected Name in $fieldNames", "Name" in fieldNames)
        assertTrue("expected Instance in $fieldNames", "Instance" in fieldNames)
    }

    @Test
    fun methodWithNestedParensInParams() {
        val src = """
            Public Module M
                Public Sub PrintAll(shapes As IEnumerable(Of Shape))
                End Sub
            End Module
        """.trimIndent()
        val members = VbParser.parse(src).types.first().members
        assertTrue("expected PrintAll, got $members", members.any { it.kind == "Sub" && it.name == "PrintAll" })
    }

    @Test
    fun bracketEscapedEnumValues() {
        val src = """
            Public Enum Kind
                Info
                [Error]
                [Stop] = 9
            End Enum
        """.trimIndent()
        val values = VbParser.parse(src).types.first().members.map { it.name }
        assertEquals(listOf("Info", "Error", "Stop"), values)
    }

    @Test
    fun multiLineLambdaEndDoesNotEscapeEnclosingMethod() {
        val src = """
            Public Class C
                Public Sub Big()
                    Dim n As Integer = items.FirstOrDefault(
                        Function(x)
                            Return x > 0
                        End Function)
                    Dim ShouldBeLocal As Integer = 5
                    Const LOCAL_CONST As Integer = 7
                End Sub
            End Class
        """.trimIndent()
        val c = VbParser.parse(src).types.first()
        val fieldNames = c.members.filter { it.kind == "Field" }.map { it.name }
        assertTrue(
            "no local Dim / Const should be a field, got $fieldNames",
            "ShouldBeLocal" !in fieldNames && "LOCAL_CONST" !in fieldNames && "n" !in fieldNames
        )
        assertTrue("Big should still be captured", c.members.any { it.name == "Big" })
    }

    @Test
    fun autoPropertiesDoNotSwallowFollowingMembers() {
        val src = """
            Public Class Result
                Public Property ReturnValue As Long
                Public Property LastError As Long
                Public Property Succeeded As Boolean
                Public Property Message As String = String.Empty
            End Class

            Public Class Other
                Public Property Kind As Integer
            End Class
        """.trimIndent()
        val r = VbParser.parse(src)
        val result = r.types.first { it.name == "Result" }
        val propNames = result.members.filter { it.kind == "Property" }.map { it.name }
        assertEquals(listOf("ReturnValue", "LastError", "Succeeded", "Message"), propNames)
        // The Other class was hidden by the phantom-property-body bug.
        assertTrue("expected Other class to exist, got ${r.types.map { it.name }}",
            r.types.any { it.name == "Other" })
    }

    @Test
    fun fullPropertyBodyStillTracksAccessors() {
        val src = """
            Public Class C
                Private _n As Integer
                Public Property N As Integer
                    Get
                        Dim scratch As Integer = 0
                        Return _n
                    End Get
                    Set(value As Integer)
                        _n = value
                    End Set
                End Property

                Public Sub Bump()
                End Sub
            End Class
        """.trimIndent()
        val c = VbParser.parse(src).types.first()
        val names = c.members.map { it.name }
        // The Dim inside the Get body must not become a Field.
        assertTrue("scratch should not be a field, got ${c.members}",
            c.members.none { it.name == "scratch" })
        // Both the Property and the Sub after it must be present.
        assertTrue("N and Bump must both be present, got $names", "N" in names && "Bump" in names)
    }

    @Test
    fun signatureClosingParenOnItsOwnLine() {
        // Real-world VB.NET pattern: last parameter has no trailing comma,
        // then the closing ")" and return type sit on their own line.
        // A trailing-char continuation check misses this because the last
        // real-content line ends with the initialiser value (e.g. "0").
        val src = """
            Public Class C
                Public Function MMLoadForwarderTable(processId As Integer,
                                                     dllName As String,
                                                     Optional preferBitness As Integer = 0
                                                     ) As Dictionary(Of String, String)
                    Dim map As New Dictionary(Of String, String)
                    Return map
                End Function
            End Class
        """.trimIndent()
        val c = VbParser.parse(src).types.first()
        val fn = c.members.firstOrNull { it.name == "MMLoadForwarderTable" }
        assertTrue("expected MMLoadForwarderTable to be captured, got ${c.members}", fn != null)
        // And the local `Dim map` inside must NOT show up as a field.
        assertTrue("map should not be a field, got ${c.members}",
            c.members.none { it.kind == "Field" && it.name == "map" })
    }

    @Test
    fun implicitLineContinuationAfterComma() {
        val src = """
            Public Module M
                Private Function LongOne(a As Integer,
                                          b As Integer,
                                          c As Integer) As Boolean
                End Function
            End Module
        """.trimIndent()
        val members = VbParser.parse(src).types.first().members
        val fn = members.firstOrNull { it.name == "LongOne" }
        assertTrue("expected LongOne, got $members", fn != null)
        assertEquals("Function", fn!!.kind)
        assertTrue("expected joined signature, got: ${fn.signature}",
            fn.signature.contains("a As Integer, b As Integer, c As Integer"))
    }

    @Test
    fun methodSignatureSplitWithUnderscore() {
        val src = """
            Public Class C
                Public Function LongMethod(ByVal a As Integer, _
                                           ByVal b As Integer, _
                                           ByVal c As Integer) As Integer
                    Return a + b + c
                End Function
            End Class
        """.trimIndent()
        val c = VbParser.parse(src).types.first()
        val long = c.members.firstOrNull { it.name == "LongMethod" }
        assertTrue("expected LongMethod, got ${c.members}", long != null)
        assertEquals("Function", long!!.kind)
        // Line index should point at the FIRST physical line of the declaration.
        assertEquals(1, long.line) // 0-based; "Public Function" is line 2 → index 1
        assertTrue("expected return type in signature: ${long.signature}", long.signature.contains("As Integer"))
    }

    @Test
    fun classHeaderSplitWithUnderscore() {
        val src = """
            Public Class Widget _
                Inherits Base _
                Implements IThing
                Public Sub Ping()
                End Sub
            End Class
        """.trimIndent()
        val r = VbParser.parse(src)
        assertEquals(listOf("Widget"), r.types.map { it.name })
        assertEquals(listOf("Ping"), r.types.first().members.map { it.name })
    }

    @Test
    fun trailingUnderscoreInIdentifierIsNotContinuation() {
        val src = """
            Public Class C
                Private foo_ As Integer
                Public Sub Bar()
                End Sub
            End Class
        """.trimIndent()
        val c = VbParser.parse(src).types.first()
        val names = c.members.map { it.name }
        assertTrue("foo_ should be a Field, got $names", "foo_" in names)
        assertTrue("Bar should still be a Sub, got $names", "Bar" in names)
    }

    @Test
    fun mustOverrideDoesNotOpenMethodBody() {
        val src = """
            Public MustInherit Class Shape
                Public MustOverride Function Area() As Double

                Public Sub Describe()
                    Console.WriteLine(Area())
                End Sub
            End Class
        """.trimIndent()
        val c = VbParser.parse(src).types.first()
        val names = c.members.map { it.name }
        assertTrue("expected Area and Describe, got $names", "Area" in names && "Describe" in names)
    }
}
