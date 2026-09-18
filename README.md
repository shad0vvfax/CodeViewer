# Code Viewer

An Android app for reading source files with a Visual‑Studio‑style
navigation bar: a **Type** dropdown on the left (Class / Module /
Structure / Interface / Enum / Record / Section) and a **Member**
dropdown on the right (Method / Sub / Function / Property / Event /
Field / Constructor / Procedure / Label / Macro / Enum value / …).
Picking an entry jumps the code view to that declaration and briefly
flashes the line so you can see where you landed.

Supported languages so far:

- Visual Basic .NET (`.vb`)
- C# (`.cs`)
- x86 / x86‑64 assembly, MASM and NASM dialects (`.asm`, `.s`,
  `.inc`, `.nasm`, `.masm`)

## Features

- Open any supported file via the system file picker, or "Open with…"
  from a file manager (the manifest registers the file extensions
  above).
- Paste code directly if you don't want to save a file first; a small
  radio picker lets you choose VB.NET / C# / Asm for the paste.
- Visual Studio–style syntax colouring: blue keywords, brick strings,
  green comments, teal types and registers, muted preprocessor
  directives. Automatic light / dark palette from the system theme.
- Structural parser recognises namespaces, nested types, generics,
  auto‑ and full properties, constructors, expression‑bodied members,
  VB `_` and implicit line continuation, multi‑line signatures broken
  after `,` or before `)`, MASM `PROC`s, NASM local‑label filtering,
  and more.
- Async load with a progress overlay (Reading / Parsing / Colouring
  stages) so large files don't show a black screen.
- RecyclerView‑backed viewer with per‑line highlighting so scrolling
  and dropdown jumps stay smooth on large files.

## Layout of the project

| Path | Purpose |
| ---- | ------- |
| `app/src/main/java/com/vbviewer/MainActivity.kt` | File picker / paste entry point. |
| `app/src/main/java/com/vbviewer/ViewerActivity.kt` | Viewer with the two navigation dropdowns. |
| `app/src/main/java/com/vbviewer/CodeLineAdapter.kt` | RecyclerView adapter that renders one syntax‑highlighted line per row. |
| `app/src/main/java/com/vbviewer/CodeOutline.kt` | Shared outline types (`ParseResult`, `TypeNode`, `MemberNode`), `Palette`, and the `Language` enum + `LanguageSupport` dispatcher. |
| `app/src/main/java/com/vbviewer/VbParser.kt` | Line‑based structural parser for VB.NET. |
| `app/src/main/java/com/vbviewer/VbHighlighter.kt` | VB.NET syntax colouriser (returns a `Spannable`). |
| `app/src/main/java/com/vbviewer/CsharpParser.kt` | Brace‑depth structural parser for C#. |
| `app/src/main/java/com/vbviewer/CsharpHighlighter.kt` | C# syntax colouriser. |
| `app/src/main/java/com/vbviewer/AsmParser.kt` | Line‑based parser for MASM / NASM assembly. |
| `app/src/main/java/com/vbviewer/AsmHighlighter.kt` | Assembly syntax colouriser (mnemonics, registers, directives). |
| `app/src/test/java/com/vbviewer/VbParserTest.kt` | JUnit tests for the VB parser (18 cases). |
| `app/src/test/java/com/vbviewer/CsharpParserTest.kt` | JUnit tests for the C# parser (8 cases). |
| `app/src/test/java/com/vbviewer/AsmParserTest.kt` | JUnit tests for the assembly parser (6 cases). |
| `samples/Sample.vb` | A tiny VB.NET file to try it out. |
| `samples/Sample.cs` | A tiny C# file to try it out. |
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

Runs the VB, C# and assembly parser suites (32 cases total) and
finishes in seconds.

## How the navigation works

`LanguageSupport.parserFor(lang).parse(source)` produces:

- A flat list of `TypeNode`s (kind, qualified name, declaration line,
  members, nested types) — this fills the **left** dropdown.
- For each `TypeNode`, its members — this fills the **right** dropdown
  after the type is picked.
- A synthetic "(File level)" bucket for members declared outside any
  type.

Choosing a member calls `LinearLayoutManager.scrollToPositionWithOffset`
on the RecyclerView — an O(1) snap scroll, no animation — and a
translucent yellow background flashes on the target row via
`notifyItemChanged`. Because each source line is its own RecyclerView
item, only the visible rows are ever measured / drawn, so scrolling
and jumps stay smooth on multi‑thousand‑line files.

## Limitations

The parsers are regex + line/brace based, not full grammars. They
handle what Visual Studio's navigation dropdowns show — including VB's
` _` and implicit line continuation, multi‑line signatures broken
after `,` or before `)`, C# auto‑properties and expression‑bodied
members with `{` on the next line, and NASM local‑label filtering —
but can still be fooled by very unusual formatting, deeply
pathological preprocessor macros or heavy templating. If you find a
real file that the outline mangles, add it to the corresponding
`*ParserTest.kt` and open a PR.
