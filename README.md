# VB Viewer

An Android app for reading source files with a Visual‑Studio‑style
navigation bar: a **Type** dropdown on the left (Class / Module /
Structure / Interface / Enum / Record) and a **Member** dropdown on
the right (Method / Sub / Function / Property / Event / Field /
Constructor / Enum value / …). Picking an entry scrolls the code view
to that declaration and flashes the line so you can see where you
landed.

Supported languages so far:

- Visual Basic .NET (`.vb`)
- C# (`.cs`)
- x86 / x86-64 assembly, MASM and NASM dialects (`.asm`, `.s`, `.inc`, `.nasm`, `.masm`)

## Features

- Open any `.vb` file via the system file picker, or "Open with…" from a
  file manager (the manifest registers `.vb` as a viewable type).
- Paste code directly if you don't want to save a file first.
- Visual Studio–style syntax colouring: blue keywords, brick strings,
  green comments, teal types, muted preprocessor directives.
- Structural parser recognises namespaces, nested types, generic type
  parameters (`Of T`), constructors (`New`), `MustOverride` members,
  `Declare Sub/Function`, custom events and enum values.
- Selectable text, horizontal + vertical scroll, monospace font.

## Layout of the project

| Path | Purpose |
| ---- | ------- |
| `app/src/main/java/com/vbviewer/MainActivity.kt` | File picker / paste entry point. |
| `app/src/main/java/com/vbviewer/ViewerActivity.kt` | Viewer with the two navigation dropdowns. |
| `app/src/main/java/com/vbviewer/CodeOutline.kt` | Shared outline types (`ParseResult`, `TypeNode`, `MemberNode`), `Palette`, and the `Language` enum + `LanguageSupport` dispatcher. |
| `app/src/main/java/com/vbviewer/VbParser.kt` | Line‑based structural parser for VB.NET. |
| `app/src/main/java/com/vbviewer/VbHighlighter.kt` | VB.NET syntax colouriser (returns a `Spannable`). |
| `app/src/main/java/com/vbviewer/CsharpParser.kt` | Brace‑depth structural parser for C#. |
| `app/src/main/java/com/vbviewer/CsharpHighlighter.kt` | C# syntax colouriser. |
| `app/src/main/java/com/vbviewer/AsmParser.kt` | Line‑based parser for MASM / NASM assembly. |
| `app/src/main/java/com/vbviewer/AsmHighlighter.kt` | Assembly syntax colouriser (mnemonics, registers, directives). |
| `app/src/test/java/com/vbviewer/VbParserTest.kt` | JUnit tests for the VB parser. |
| `app/src/test/java/com/vbviewer/CsharpParserTest.kt` | JUnit tests for the C# parser. |
| `app/src/test/java/com/vbviewer/AsmParserTest.kt` | JUnit tests for the assembly parser. |
| `samples/Sample.vb` | A tiny VB.NET file to try it out. |
| `samples/Sample.cs` | A tiny C# file to try it out. |
| `samples/Sample.asm` | A tiny NASM x86-64 file to try it out. |
| `samples/Sample-masm.asm` | A tiny MASM 32-bit file to try it out. |

## Adding another language

`CodeOutline.kt` defines the language‑neutral contract:

- `interface CodeParser { fun parse(source: String): ParseResult }`
- `interface Highlighter { fun highlight(text: CharSequence, palette: Palette): Spannable }`
- `enum class Language(val extensions: Set<String>)`
- `object LanguageSupport { parserFor(lang), highlighterFor(lang) }`

To add a new language: add an entry to `Language`, implement a
`CodeParser` and `Highlighter` for it, and add the two branches to
`LanguageSupport`.

## Building

Open the project in Android Studio (Giraffe or newer). It uses:

- Android Gradle Plugin 8.11.1 (Gradle 9.0)
- Kotlin 2.0.21
- Kotlin 1.9.24
- `compileSdk` 34, `minSdk` 24, `targetSdk` 34
- View‑binding, Material Components

Or from the command line, once you have the Android SDK installed and
`ANDROID_HOME` set, run:

```
./gradlew installDebug
```

(The `gradle-wrapper.jar` isn't committed — Android Studio will generate
it for you the first time you open the project, or you can run
`gradle wrapper` in the project root.)

## How the navigation works

`VbParser.parse(source)` produces:

- A flat list of `TypeNode`s (declaration line, end line, kind, qualified
  name, members, nested types) — this fills the **left** dropdown.
- For each `TypeNode`, its members — this fills the **right** dropdown
  after the type is picked.
- A synthetic "(File level)" bucket for members declared outside any
  type.

Choosing an entry calls `TextView.getLayout().getLineTop(line)` and
smooth‑scrolls the `NestedScrollView` to that Y. A translucent yellow
`BackgroundColorSpan` briefly highlights the target line.

## Limitations

The parser is regex/line based, not a full VB grammar. It handles the
constructs Visual Studio's navigation dropdowns show and folds VB's
` _` line continuation before matching, so signatures split across
lines still resolve. It can still be fooled by deeply pathological
preprocessor macros or other unusual formatting. If you find a real
file it mangles, add it to `VbParserTest.kt` and open a PR.
