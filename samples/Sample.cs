// A small C# sample to try out VB Viewer's C# navigation dropdowns.
using System;
using System.Collections.Generic;

namespace Acme.Samples;

public interface IShape
{
    double Area();
}

public abstract class Shape : IShape
{
    protected string _name;

    public Shape(string name)
    {
        _name = name;
    }

    public abstract double Area();

    public virtual string Describe() => $"{_name} area={Area()}";
}

public sealed class Circle : Shape
{
    private readonly double _radius;

    public Circle(double r) : base("Circle")
    {
        _radius = r;
    }

    public override double Area() => Math.PI * _radius * _radius;

    public double Radius { get { return _radius; } }
}

public static class ShapeFactory
{
    public static Circle MakeCircle(double radius) => new(radius);

    public static void PrintAll(IEnumerable<IShape> shapes)
    {
        foreach (var s in shapes) Console.WriteLine(s.Area());
    }
}

public enum Severity
{
    Info,
    Warning = 5,
    Error,
    Critical
}

public record Point(int X, int Y);
