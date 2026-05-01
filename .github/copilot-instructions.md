# Copilot Instructions

## Project Overview

This is **RobotFramework Helper** — an IntelliJ Platform plugin (targeting PyCharm/PyCharm Community) that provides Robot Framework language support: syntax highlighting, code completion, find usages, refactoring, run configurations, and debugging.

- Plugin ID: `com.github.nghiatm.robotframeworkplugin`
- Target platform: `PC` (PyCharm) and `PCC` (PyCharm Community), version `2024.2`
- Requires the Python plugin (`com.intellij.modules.python`)

## Build & Run Commands

```bash
# Build the plugin
./gradlew build

# Run plugin in a sandboxed IDE instance
./gradlew runIde

# Run static analysis (detekt)
./gradlew detekt

# Run Kotlin linter
./gradlew ktlintCheck

# Auto-fix Kotlin linting issues
./gradlew ktlintFormat

# Verify compatibility against multiple IDE versions
./gradlew runPluginVerifier

# Publish to JetBrains Marketplace
./gradlew publishPlugin
```

There are no automated tests in this project.

## Architecture

### Package Layout

```
psi/                   — Core language infrastructure (lexer, parser, PSI elements, token types)
psi/element/           — PSI node interface + Impl pairs (keyword definitions, variables, imports, etc.)
psi/ref/               — Reference resolution: keywords, variables, Python interop
psi/util/              — Pattern matching, variable utilities, performance tracking
psi/dto/               — Lightweight data transfer objects (ImportType, KeywordDto, VariableDto)
psi/manip/             — ElementManipulators for rename/refactor support

ide/                   — IDE integrations (completion, structure view, folding, commenting)
ide/action/            — Context menu run actions (standard robot, pabot, select text)
ide/config/            — Plugin settings UI and persistent state
ide/execution/         — Run configuration, line marker, program runner, debug breakpoints
ide/inspections/       — Inspections organized by category: compilation, readability, complexity, cleanup
ide/projectview/       — Project tree nodes (robot file, keyword nodes)
ide/structure/         — Structure view (file outline)
ide/hints/             — Inlay hints (variable hints)
ide/usage/             — Find Usages provider
ide/search/            — Reference search (Python cross-references)
```

### Data Flow

1. **Lexer** (`RobotLexer`) tokenises `.robot`/`.resource` files using state-machine logic (heading state drives token classification).
2. **Parser** (`RobotParser`) builds a PSI tree from tokens. `RobotKeywordProvider` holds the static table of recognized headings and settings keywords.
3. **PSI elements** in `psi/element/` wrap AST nodes; each non-trivial element has an interface and an `*Impl` class.
4. **References** in `psi/ref/` resolve keywords and variables across files. `RobotFileManager` handles `.robot`/`.resource` and Python library lookups; `PythonResolver` / `RobotPythonWrapper` bridge into the Python plugin's PSI.
5. **`RobotProjectData`** (project-level service) holds the file/PSI cache and global variable state. It uses `WeakHashMap` + `SmartPsiElementPointer` to avoid stale references after project reload.

## Key Conventions

### PSI Element Pattern
Every non-leaf element has a paired interface and implementation:
- `KeywordDefinition` / `KeywordDefinitionImpl`
- `Variable` / `VariableImpl`
- `Import` / `ImportImpl`

Implementations extend `RobotPsiElementBase`. Always add new element types to `RobotTokenTypes` as `RobotElementType` constants.

### Keyword & Variable Matching
Keyword matching is case-insensitive with spaces and underscores treated as equivalent. Use `PatternUtil.getVariablePattern()` and `PatternUtil.matchesKeyword()` rather than raw string comparisons. Variable sigils `${}`, `@{}`, `&{}`, `%{}` are all handled.

### Inspections
- All inspections live under `ide/inspections/` grouped into sub-packages: `compilation`, `cleanup`, `readability`, `complexity`.
- New inspections should extend `SimpleRobotInspection` and be registered in `plugin.xml` with `bundle="messages.RobotBundle"` and a key from `RobotBundle.properties`.

### Configuration / Settings
- **Application-level** persistent settings: `RobotOptionsProvider` (registered as `<applicationService>`).
- **Project-level** configurable UI: `RobotConfiguration` (registered under `groupId="language"`).
- Read settings anywhere via `RobotOptionsProvider.getInstance()`.

### Caching
Use `RobotProjectData.getInstance(project)` for any project-scoped cache. Never store raw `PsiElement` references in static fields — use `SmartPsiElementPointer` or the project service's cache methods to avoid "Project already disposed" errors.

### Plugin XML
All extensions, actions, and services must be declared in `src/main/resources/META-INF/plugin.xml`. The Python Community vs Ultimate split is handled via `pythonCore-config.xml` / `pythonId-config.xml`.

### Versioning
Plugin version is in `gradle.properties` (`pluginVersion`). The `CHANGELOG.md` follows Keep-a-Changelog format and is parsed by `gradle-changelog-plugin`; the `[Unreleased]` section is used automatically.
