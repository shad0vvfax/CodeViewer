package com.codeviewer

import org.junit.Assert.assertTrue
import org.junit.Test

class CppParserTest {

    @Test
    fun classWithMembers() {
        val src = """
            #include <iostream>

            namespace acme {

            class Widget {
            public:
                Widget();
                int bump(int delta);
                int count() const { return _count; }
            private:
                int _count = 0;
            };

            } // namespace acme
        """.trimIndent()
        val r = CppParser.parse(src)
        val names = r.types.map { it.qualifiedName + ":" + it.kind }
        assertTrue("expected Widget in $names", names.contains("acme::Widget:Class"))
        val widget = r.types.first { it.name == "Widget" }
        val kinds = widget.members.map { it.kind + ":" + it.name }.toSet()
        assertTrue(kinds.contains("Function:bump"))
        assertTrue(kinds.contains("Function:count"))
    }

    @Test
    fun enumAndStruct() {
        val src = """
            namespace x {

            enum class Severity { Info, Warning, Error };

            struct Point { int x; int y; };

            } // ns
        """.trimIndent()
        val r = CppParser.parse(src)
        val names = r.types.map { it.qualifiedName + ":" + it.kind }
        assertTrue(names.contains("x::Severity:Enum"))
        assertTrue(names.contains("x::Point:Struct"))
        val sev = r.types.first { it.name == "Severity" }
        val values = sev.members.map { it.name }
        assertTrue(values.contains("Info"))
        assertTrue(values.contains("Warning"))
        assertTrue(values.contains("Error"))
    }

    @Test
    fun freeFunctions() {
        val src = """
            int main(int argc, char** argv) {
                return 0;
            }

            static void helper(int x) {
                // body
            }
        """.trimIndent()
        val r = CppParser.parse(src)
        val names = r.fileLevel.map { it.name }
        assertTrue("main at file-level: $names", names.contains("main"))
        assertTrue("helper at file-level: $names", names.contains("helper"))
    }

    @Test
    fun cStyleStruct() {
        val src = """
            struct point { int x; int y; };

            void init_point(struct point* p) {
                p->x = 0;
                p->y = 0;
            }
        """.trimIndent()
        val r = CppParser.parse(src)
        val types = r.types.map { it.name + ":" + it.kind }
        assertTrue(types.contains("point:Struct"))
        val fileNames = r.fileLevel.map { it.name }
        assertTrue("init_point at file-level: $fileNames", fileNames.contains("init_point"))
    }

    @Test
    fun windowsStyleFunctions() {
        val src = """
            #include <windows.h>

            BOOL WINAPI DllMain(HINSTANCE h, DWORD reason, LPVOID reserved);
            HANDLE OpenProcessHandle(DWORD pid);
            void __stdcall MyCallback(HWND hwnd, UINT msg);
        """.trimIndent()
        val r = CppParser.parse(src)
        val names = r.fileLevel.map { it.name }
        assertTrue("DllMain missing: $names", names.contains("DllMain"))
        assertTrue("OpenProcessHandle missing: $names", names.contains("OpenProcessHandle"))
        assertTrue("MyCallback missing: $names", names.contains("MyCallback"))
    }

    @Test
    fun outOfClassDefinitionsRouteToOwningType() {
        val src = """
            class Logger {
            public:
                Logger();
                ~Logger();
                void log(const char* msg);
            private:
                int _n;
            };

            Logger::Logger() : _n(0) {}
            Logger::~Logger() {}
            void Logger::log(const char* msg) { }
        """.trimIndent()
        val r = CppParser.parse(src)
        val logger = r.types.first { it.name == "Logger" }
        val kinds = logger.members.map { it.kind + ":" + it.name }
        // Each member appears exactly once - the out-of-class defn
        // replaces the in-class decl so the dropdown jumps to the
        // implementation.
        assertTrue("Constructor missing: $kinds", kinds.contains("Constructor:Logger"))
        assertTrue("Destructor missing: $kinds", kinds.contains("Destructor:~Logger"))
        assertTrue("log missing: $kinds", kinds.contains("Function:log"))
        assertTrue("fileLevel should be empty: ${r.fileLevel}", r.fileLevel.isEmpty())
    }

    @Test
    fun ignoresBlockComments() {
        val src = """
            /* a block comment that
               mentions class Fake { }; here
            */
            class Real {};
        """.trimIndent()
        val r = CppParser.parse(src)
        val names = r.types.map { it.name }
        assertTrue(names.contains("Real"))
        assertTrue(!names.contains("Fake"))
    }
}
