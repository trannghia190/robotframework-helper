# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Overview

This repository is **RobotFramework Helper**, an IntelliJ Platform plugin for **PyCharm / PyCharm Community** that adds Robot Framework language support and execution tooling. The plugin targets the PyCharm platform (`platformType=PC`) and depends on the Python plugin.

Key identifiers and platform settings come from `gradle.properties`:
- Plugin ID: `com.github.nghiatm.robotframeworkplugin`
- Plugin name: `RobotFramework Helper`
- Target IDE platform: `PC-2024.2`
- Required plugin dependency: `PythonCore` / optional `Pythonid`
- Gradle is pinned to **JDK 17** via `org.gradle.java.home`; use JDK 17 for builds.

## Common commands

```bash
# Build the plugin
./gradlew build

# Run the plugin in a sandbox IDE instance
./gradlew runIde

# Run static analysis
./gradlew detekt
./gradlew ktlintCheck

# Auto-fix Kotlin style issues
./gradlew ktlintFormat

# Verify plugin compatibility against configured IDE versions
./gradlew runPluginVerifier

# Produce distributable artifact
./gradlew buildPlugin
```

There is currently **no automated test suite** in this repository, so there is no command for running all tests or a single test. Validation is primarily through Gradle checks plus manual testing in a sandbox IDE started with `./gradlew runIde`.

## Important files

- `build.gradle.kts` — Gradle build, IntelliJ plugin setup, lint tasks, plugin verifier, plugin description extraction from `README.md`
- `gradle.properties` — plugin version, target IDE platform, dependency plugins, required JDK
- `src/main/resources/META-INF/plugin.xml` — main extension point registration for language support, inspections, run configs, debugger, actions, services
- `src/main/resources/META-INF/pythonCore-config.xml` / `pythonId-config.xml` — split configuration for Community vs Ultimate Python plugin variants
- `src/main/resources/debugger/rf_debugger_listener.py` — bundled Python-side debugger listener used by the IDE debug runner
- `README.md` — user-facing feature list; the section between `<!-- Plugin description -->` markers is embedded into the published plugin manifest

## High-level architecture

The codebase has two major areas under `src/main/java/com/github/nghiatm/robotframeworkplugin/`:

- `psi/` — Robot Framework language implementation
- `ide/` — IntelliJ/PyCharm integrations built on top of that language layer

### Language layer (`psi/`)

This is the core implementation of Robot Framework support:

- `RobotLexer` tokenizes `.robot` and `.resource` files.
- `RobotParser` builds the PSI tree.
- `RobotParserDefinition` wires lexer/parser/file element creation into the IntelliJ language API.
- `RobotTokenTypes` / `RobotElementType` define token and PSI element types.
- `RobotKeywordProvider` holds the static vocabulary of headings/settings used during lexing/parsing.
- `psi/element/` contains PSI element interface/implementation pairs such as keyword definitions, imports, variables, headings, and arguments.
- `psi/manip/` contains element manipulators used by rename/refactor flows.

When adding new syntax-aware behavior, the usual path is: token type → parser / PSI element → references / inspections / IDE hooks.

### Resolution and project-scoped data

Cross-file and cross-language resolution is centered in `psi/ref/` and `RobotProjectData`:

- `RobotFileManager` handles locating Robot and resource files plus imported Python libraries.
- `PythonResolver`, `RobotPythonWrapper`, and related classes bridge into the Python plugin PSI/model.
- `RobotKeywordReference`, `RobotVariableReference`, and `RobotArgumentReference` implement resolution/navigation behavior.
- `RobotProjectData` is the project-level service registered in `plugin.xml`; it stores caches and global/built-in variable state for the project.

A key design point is that project state is cached at the service layer rather than scattered across static globals. If adding cache-like behavior, follow the existing `RobotProjectData` pattern.

### IDE integration layer (`ide/`)

The `ide/` tree contains editor and UI behavior powered by the PSI layer:

- `RobotCompletionContributor` — completion and suggestions
- `ide/usage/` and `ide/search/` — find usages and Python-side reference search
- `ide/structure/` and `ide/projectview/` — structure view and project tree integration
- `ide/hints/` — inlay hints
- `ide/inspections/` — inspections grouped by `compilation`, `readability`, `complexity`, and `cleanup`
- `ide/config/` — settings UI and persistent plugin options
- `ide/action/` — context menu actions for running Robot tests in different modes
- `ide/execution/` — run configurations, runners, line markers, console properties, and debugger integration

### Execution and debugging flow

Execution support is implemented in `ide/execution/`:

- `RobotRunConfiguration` is the persisted run configuration model. It stores suite path, test name/pattern, extra CLI args, and the Python module to execute (for example `robot.run` or `pabot.pabot`).
- `RobotRunConfigurationProducerV2` and `RobotRunLineMarkerProvider` derive runnable targets from editor/project context.
- `RobotProgramRunner` handles normal execution.
- `RobotDebugProgramRunner` and `RobotDebugServer` implement debugging.

Debugging is a two-part system:

1. The IDE starts a local TCP server (`RobotDebugServer`).
2. The bundled Python listener at `src/main/resources/debugger/rf_debugger_listener.py` connects back to that server.
3. The protocol is line-based (`BREAKPOINT`, `READY`, `CONTINUE`, `STEP_OVER`, `STEP_INTO`, `STOP`, `STOPPED`, `ENDED`, plus variable exchange messages).

If you change debugger behavior, inspect both the Java/Kotlin execution classes and the Python listener together; they are tightly coupled by this protocol.

## Configuration and extension points

`src/main/resources/META-INF/plugin.xml` is the authoritative map of what the plugin contributes to the IDE. It registers:

- Robot file types for `.robot` and `.resource`
- parser, syntax highlighter, folding, commenter, structure view, and spellchecking hooks
- completion, find usages, references search, inlay hints, and project view integration
- application/project services
- run configurations, runners, run line markers, and breakpoint types
- inspections and actions

When adding a new IDE capability, check `plugin.xml` early; many changes require both code and registration.

## Existing conventions worth preserving

- PSI elements generally use interface + `Impl` pairs in `psi/element/`.
- Inspections are organized by category under `ide/inspections/` and registered individually in `plugin.xml` with bundle keys from `messages/RobotBundle.properties`.
- User-visible plugin text is centralized in resource bundles under `src/main/resources/messages/`.
- The plugin description published to JetBrains Marketplace is sourced from the marked section in `README.md`, so edits there can affect published metadata.
- Support for PyCharm Community vs Ultimate is handled through separate optional config XML files rather than branching inside a single plugin descriptor.

## Manual validation expectations

Because there is no automated test suite, the most useful validation for behavior changes is usually:

1. `./gradlew build`
2. `./gradlew ktlintCheck detekt`
3. `./gradlew runIde`
4. Reproduce the relevant editor/run/debug scenario inside the sandbox IDE

For debugger or run-configuration changes, prefer validating with an actual Robot Framework project in the sandbox IDE rather than relying only on compilation.