package com.codeviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RustParserTest {

    @Test
    fun structImplAndFunctions() {
        val src = """
            pub struct Widget {
                pub name: String,
                count: u32,
            }

            impl Widget {
                pub fn new(name: String) -> Self {
                    Widget { name, count: 0 }
                }

                pub fn bump(&mut self, delta: u32) -> u32 {
                    self.count += delta;
                    self.count
                }
            }

            fn free_function(x: i32) -> i32 { x + 1 }
        """.trimIndent()
        val r = RustParser.parse(src)
        val names = r.types.map { it.kind to it.name }.toSet()
        assertTrue("got $names", names.contains("Struct" to "Widget"))
        assertTrue("got $names", names.any { it.first == "Impl" && it.second.startsWith("Widget") })
        val impl = r.types.first { it.kind == "Impl" }
        val m = impl.members.map { it.name }.toSet()
        assertTrue("got $m", m.containsAll(listOf("new", "bump")))
        val struct = r.types.first { it.kind == "Struct" && it.name == "Widget" }
        val fields = struct.members.map { it.name }.toSet()
        assertTrue("got $fields", fields.containsAll(listOf("name", "count")))
        val files = r.fileLevel.map { it.name }.toSet()
        assertTrue("got $files", files.contains("free_function"))
    }

    @Test
    fun enumVariantsAndTrait() {
        val src = """
            enum Color {
                Red,
                Green(u8),
                Named { name: String },
            }

            pub trait Shape {
                fn area(&self) -> f64;
                fn perimeter(&self) -> f64 { 0.0 }
            }
        """.trimIndent()
        val r = RustParser.parse(src)
        val color = r.types.first { it.name == "Color" }
        assertEquals("Enum", color.kind)
        val variants = color.members.filter { it.kind == "EnumVariant" }.map { it.name }.toSet()
        assertTrue("got $variants", variants.containsAll(listOf("Red", "Green", "Named")))
        val shape = r.types.first { it.name == "Shape" }
        assertEquals("Trait", shape.kind)
        val m = shape.members.map { it.name }.toSet()
        assertTrue("got $m", m.containsAll(listOf("area", "perimeter")))
    }

    @Test
    fun implTraitForTypeRoutesToType() {
        val src = """
            pub struct Greeter;

            impl Display for Greeter {
                fn fmt(&self, f: &mut Formatter<'_>) -> fmt::Result {
                    write!(f, "hi")
                }
            }
        """.trimIndent()
        val r = RustParser.parse(src)
        val names = r.types.map { it.name }
        assertTrue("got $names", names.contains("Greeter"))
        // The impl block registers under "Greeter : Display"
        val impl = r.types.first { it.kind == "Impl" }
        assertTrue("got ${impl.name}", impl.name.contains("Display") || impl.name.contains("Greeter"))
        assertTrue(impl.members.any { it.name == "fmt" })
    }

    @Test
    fun constStaticAndTypeAlias() {
        val src = """
            pub const MAX: u32 = 100;
            static NAME: &str = "widget";
            pub type Pair = (i32, i32);
        """.trimIndent()
        val r = RustParser.parse(src)
        val filenames = r.fileLevel.map { it.kind + ":" + it.name }.toSet()
        assertTrue("got $filenames", filenames.contains("Constant:MAX"))
        assertTrue("got $filenames", filenames.contains("Static:NAME"))
        val alias = r.types.first { it.name == "Pair" }
        assertEquals("TypeAlias", alias.kind)
    }

    @Test
    fun nestedBlockCommentsAreSkipped() {
        val src = """
            /* outer /* { } */ still comment */
            struct A {
                x: i32,
                y: i32,
            }
        """.trimIndent()
        val r = RustParser.parse(src)
        val a = r.types.first { it.name == "A" }
        val names = a.members.map { it.name }.toSet()
        assertTrue("got $names", names.containsAll(listOf("x", "y")))
    }
}
