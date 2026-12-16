# Code Viewer

An Android app for reading source files with a Visual‑Studio‑style
navigation bar: a **Type** dropdown on the left (Class / Module /
Structure / Interface / Enum / Record / Union / Section) and a
**Member** dropdown on the right (Method / Sub / Function / Property /
Event / Field / Constructor / Destructor / Procedure / Label / Macro /
Enum value / …). Picking an entry jumps the code view to that
declaration and briefly flashes the line so you can see where you
landed.

Supported languages so far:

- Visual Basic .NET (`.vb`)
- C# (`.cs`)
- C / C++ (`.c`, `.cc`, `.cpp`, `.cxx`, `.c++`, `.h`, `.hh`, `.hpp`,
  `.hxx`, `.h++`, `.ipp`, `.tpp`, `.inl`)
- Java (`.java`)
- Kotlin (`.kt`, `.kts`)
- Python (`.py`, `.pyw`, `.pyi`)
- Go (`.go`)
- Rust (`.rs`)
- x86 / x86‑64 assembly, MASM and NASM dialects (`.asm`, `.s`,
  `.inc`, `.nasm`, `.masm`)

## Features

- Open any supported file via the system file picker, or "Open with…"
  from a file manager (the manifest registers every extension above).
- Paste code directly if you don't want to save a file first; a radio
  picker on the paste dialog lets you choose VB.NET / C# / C/C++ /
  Java / Kotlin / Python / Go / Rust / Asm.
- Visual Studio–style syntax colouring with an automatic light / dark
  palette from the system theme:
  - Blue keywords and language primitives.
  - Teal types, including user‑defined types in declaration /
    cast / `sizeof` / `template arg` positions, static type access
    (`Marshal.GetLastWin32Error`, `std::vector`), attribute names
    (`[DllImport]`, `<Flags>`), the full stdlib / `<stdint.h>`
    set, and the Microsoft pointer‑typedef conventions
    (`PIMAGE_*`, `PFN_*`, `PPEB*`, `PLIST_*`, `PWSTR`, `PDWORD`,
    `LPCWSTR`, `HANDLE`, `HWND`, `HRESULT`, `LPARAM`, …).
  - Preprocessor‑grey `#include` / `#define` / `#if…` directives
    (with trailing `// comment` still painted green), plus
    UPPER_SNAKE macro and `#define` constant references.
  - Mint numbers including VB `&H` / `&O` / `&B` literals with the
    full typed‑literal suffix set (`US` / `UI` / `UL` / `S` / `I` /
    `L` / `F` / `R` / `D`).
  - Gold function / method call names, control‑flow keywords
    excluded so `if (…)` stays blue.
  - MSVC extensions (`__declspec`, `__cdecl`, `__stdcall`,
    `__forceinline`, `__try`, `__uuidof`, …) and Win32 / COM
    calling‑convention annotations (`WINAPI`, `APIENTRY`,
    `CALLBACK`, `NTAPI`, `STDMETHODIMP`, …) painted like keywords.
- Structural parser recognises namespaces, nested types, generics /
  templates, auto‑ and full properties, constructors, destructors,
  expression‑bodied members, VB `_` and implicit line continuation,
  multi‑line signatures broken after `,` or before `)`, C++
  out‑of‑class definitions (`void Logger::log(...)` routes to
  `Logger` and replaces any in‑class declaration's line so the
  jump lands on the implementation), MASM `PROC`s, NASM
  local‑label filtering, and more.
- Toolbar overflow menu:
  - **Search** — incremental find with match count, previous / next
    navigation, highlight of all matches and a brighter highlight
    on the current one.
  - **Line numbers** — toggle a gutter beside the code.
- Async load with a progress overlay (Reading / Parsing / Colouring
  stages) so large files don't show a black screen.
- RecyclerView‑backed viewer with per‑line highlighting so scrolling
  and dropdown jumps stay smooth on files of any size.

## Layout of the project

| Path | Purpose |
| ---- | ------- |
| `app/src/main/java/com/codeviewer/MainActivity.kt` | File picker / paste entry point. |
| `app/src/main/java/com/codeviewer/ViewerActivity.kt` | Viewer with the two navigation dropdowns, toolbar menu, and search bar. |
| `app/src/main/java/com/codeviewer/CodeLineAdapter.kt` | RecyclerView adapter that renders one syntax‑highlighted line per row, with optional gutter and search‑match painting. |
| `app/src/main/java/com/codeviewer/CodeOutline.kt` | Shared outline types (`ParseResult`, `TypeNode`, `MemberNode`), `Palette`, and the `Language` enum + `LanguageSupport` dispatcher. |
| `app/src/main/java/com/codeviewer/VbParser.kt` | Line‑based structural parser for VB.NET. |
| `app/src/main/java/com/codeviewer/VbHighlighter.kt` | VB.NET syntax colouriser. |
| `app/src/main/java/com/codeviewer/CsharpParser.kt` | Brace‑depth structural parser for C#. |
| `app/src/main/java/com/codeviewer/CsharpHighlighter.kt` | C# syntax colouriser. |
| `app/src/main/java/com/codeviewer/CppParser.kt` | Brace‑depth structural parser for C / C++, with out‑of‑class definition routing. |
| `app/src/main/java/com/codeviewer/CppHighlighter.kt` | C / C++ syntax colouriser. |
| `app/src/main/java/com/codeviewer/JavaParser.kt` | Brace‑depth structural parser for Java. |
| `app/src/main/java/com/codeviewer/JavaHighlighter.kt` | Java syntax colouriser. |
| `app/src/main/java/com/codeviewer/KotlinParser.kt` | Brace‑depth structural parser for Kotlin, including top‑level declarations and primary‑constructor properties. |
| `app/src/main/java/com/codeviewer/KotlinHighlighter.kt` | Kotlin syntax colouriser. |
| `app/src/main/java/com/codeviewer/PythonParser.kt` | Indentation‑based structural parser for Python (classes, async / sync functions, decorator‑annotated members). |
| `app/src/main/java/com/codeviewer/PythonHighlighter.kt` | Python syntax colouriser. |
| `app/src/main/java/com/codeviewer/GoParser.kt` | Brace‑depth structural parser for Go, with receiver methods routed to their declaring type. |
| `app/src/main/java/com/codeviewer/GoHighlighter.kt` | Go syntax colouriser. |
| `app/src/main/java/com/codeviewer/RustParser.kt` | Brace‑depth structural parser for Rust (structs / enums / traits / `impl` blocks / modules / aliases). |
| `app/src/main/java/com/codeviewer/RustHighlighter.kt` | Rust syntax colouriser. |
| `app/src/main/java/com/codeviewer/AsmParser.kt` | Line‑based parser for MASM / NASM assembly. |
| `app/src/main/java/com/codeviewer/AsmHighlighter.kt` | Assembly syntax colouriser. |
| `app/src/test/java/com/codeviewer/VbParserTest.kt` | JUnit tests for the VB parser. |
| `app/src/test/java/com/codeviewer/CsharpParserTest.kt` | JUnit tests for the C# parser. |
| `app/src/test/java/com/codeviewer/CppParserTest.kt` | JUnit tests for the C / C++ parser. |
| `app/src/test/java/com/codeviewer/JavaParserTest.kt` | JUnit tests for the Java parser. |
| `app/src/test/java/com/codeviewer/KotlinParserTest.kt` | JUnit tests for the Kotlin parser. |
| `app/src/test/java/com/codeviewer/PythonParserTest.kt` | JUnit tests for the Python parser. |
| `app/src/test/java/com/codeviewer/GoParserTest.kt` | JUnit tests for the Go parser. |
| `app/src/test/java/com/codeviewer/RustParserTest.kt` | JUnit tests for the Rust parser. |
| `app/src/test/java/com/codeviewer/AsmParserTest.kt` | JUnit tests for the assembly parser. |
| `samples/Sample.vb` | A tiny VB.NET file to try it out. |
| `samples/Sample.cs` | A tiny C# file to try it out. |
| `samples/Sample.java` | A tiny Java file to try it out. |
| `samples/Sample.kt` | A tiny Kotlin file to try it out. |
| `samples/Sample.py` | A tiny Python file to try it out. |
| `samples/sample.go` | A tiny Go file to try it out. |
| `samples/sample.rs` | A tiny Rust file to try it out. |
| `samples/Sample.asm` | A tiny NASM x86‑64 file to try it out. |
| `samples/Sample-masm.asm` | A tiny MASM 32‑bit file to try it out. |

## Adding another language

`CodeOutline.kt` defines the language‑neutral contract:

- `interface CodeParser { fun parse(source: String): ParseResult }`
- `interface Highlighter { fun highlight(text: CharSequence, palette: Palette): Spannable }`
- `enum class Language(val displayName: String, val extensions: Set<String>)`
- `object LanguageSupport { parserFor(lang), highlighterFor(lang) }`

To add a new language: add an entry to `Language` with its file
extensions, implement a `CodeParser` and a `Highlighter` for it, and
add the two branches to `LanguageSupport`. The viewer picks parser +
highlighter automatically from the filename extension.

## Building

Open the project in Android Studio (Ladybug / 2024.2 or newer). It uses:

- Android Gradle Plugin 9.4.1 (Gradle 9.7.1)
- Kotlin from AGP's built‑in Kotlin support (no separate KGP applied)
- `compileSdk` 37, `minSdk` 24, `targetSdk` 35 (edge‑to‑edge enabled
  as Android 15+ requires)
- View‑binding, Material Components, RecyclerView, coroutines

**JDK requirement**: AGP 9.x requires JDK **21 or newer** to run
Gradle. Studio ships its own JBR (21+); if you build from the command
line, point Studio's Gradle JDK — or `$JAVA_HOME` for the wrapper — at
a JDK 21+.

From the command line, once the Android SDK is installed and
`ANDROID_HOME` is set:

```
./gradlew installDebug
```

`gradle-wrapper.jar` isn't committed — Android Studio will generate it
for you the first time you open the project, or you can run
`gradle wrapper` in the project root once.

### Running the parser tests without the Android SDK

The parsers are pure Kotlin/JVM, so you can iterate on them without
any Android tooling:

```
./gradlew :app:testDebugUnitTest
```

Runs the VB, C#, C / C++, Java, Kotlin, Python, Go, Rust and assembly
parser suites and finishes in seconds.

## How the navigation works

`LanguageSupport.parserFor(lang).parse(source)` produces:

- A flat list of `TypeNode`s (kind, qualified name, declaration line,
  members, nested types) — this fills the **left** dropdown.
- For each `TypeNode`, its members — this fills the **right** dropdown
  after the type is picked.
- A synthetic "(File level)" bucket for members declared outside any
  type (free functions, top‑level assembly labels, etc.).

Choosing a member calls `LinearLayoutManager.scrollToPositionWithOffset`
on the RecyclerView — an O(1) snap scroll, no animation — and a
translucent yellow background flashes on the target row via
`notifyItemChanged`. Because each source line is its own RecyclerView
item, only the visible rows are ever measured / drawn, so scrolling
and jumps stay smooth on multi‑thousand‑line files.

## Limitations

The parsers are regex + line / brace based, not full grammars. They
handle what Visual Studio's navigation dropdowns show — including VB's
` _` and implicit line continuation, multi‑line signatures broken
after `,` or before `)`, C# auto‑properties and expression‑bodied
members with `{` on the next line, C / C++ out‑of‑class definitions
and destructors, NASM local‑label filtering, and more — but can still
be fooled by very unusual formatting, deeply pathological preprocessor
macros or heavy templating. If you find a real file that the outline
mangles, add it to the corresponding `*ParserTest.kt` and open a PR.

Similarly the highlighters are regex‑based, not semantic. The rules
match what VS and VS Code approximate for files without a language
server: user types in declaration / cast / `sizeof` positions, Windows
pointer‑typedef conventions, UPPER_SNAKE macros skipped at their own
declaration site (so `Private Const FOO As Integer = &H30` leaves
`FOO` default), and so on. True local‑variable / parameter semantic
tokens would need clangd / Roslyn and aren't attempted.
