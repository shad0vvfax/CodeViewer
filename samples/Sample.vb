' A small VB.NET sample to try out VB Viewer's navigation dropdowns.
Imports System
Imports System.Collections.Generic

Namespace Acme.Samples

    Public MustInherit Class Shape
        Protected _name As String

        Public Sub New(ByVal name As String)
            _name = name
        End Sub

        Public MustOverride Function Area() As Double

        Public Overridable Function Describe() As String
            Return _name & " with area " & Area().ToString()
        End Function
    End Class

    Public Class Circle
        Inherits Shape

        Private ReadOnly _radius As Double

        Public Sub New(ByVal r As Double)
            MyBase.New("Circle")
            _radius = r
        End Sub

        Public Overrides Function Area() As Double
            Return Math.PI * _radius * _radius
        End Function
    End Class

    Public Module ShapeFactory
        Public Function MakeCircle(radius As Double) As Circle
            Return New Circle(radius)
        End Function

        Public Sub PrintAll(shapes As IEnumerable(Of Shape))
            For Each s In shapes
                Console.WriteLine(s.Describe())
            Next
        End Sub
    End Module

    Public Enum Severity
        Info
        Warning = 5
        [Error]
        Critical
    End Enum

End Namespace
