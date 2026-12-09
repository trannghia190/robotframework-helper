## [1.2.10.7]
### Added
- Report an error when an inline Python expression `${{ ... }}` is used where a keyword name is expected, e.g. `${a}=    ${{ 1 + 2 }}`. Such a line is invalid (the cell after `${a}=` is a keyword name, and an expression evaluates to a value), so Robot Framework fails at run time with "Keyword name cannot be empty." The new `RobotInlinePythonAsKeyword` inspection flags it in the editor and suggests using `VAR` or `Set Variable`. Inline Python used as a keyword argument, an `IF`/`WHILE` condition, or the value of `VAR` is not reported.

### Fixed
- Do not tokenize an inline Python expression as a variable definition. Previously `${a}=    ${{ 1 + 2 }}` (and the standalone `${{ ... }}`) turned the expression into a second `VARIABLE_DEFINITION`.

## [1.2.10.6]
### Added
- Structured test results in the Run tool window: a suite/test tree with pass/fail/skip status, failure messages and durations, built from TeamCity service messages emitted by the new bundled `rf_test_runner_listener.py`. Clicking a test node jumps to its definition in the `.robot` file via a `robot://` test locator.
- Support the Robot Framework variable type annotation syntax `\${name: type}` (e.g. `\${example: int}`). The declared variable is `name` (the type is ignored for resolution), so a reference `\${example}` resolves to `\${example: int}`. Without the space, `\${a:int}` keeps the colon as part of the name, matching Robot Framework's behaviour.

### Fixed
- Do not report inline Python evaluation `${{ ... }}` that references variables inside it (e.g. `${{ str(${i}) }}`) as a "Usage of nested variable".
- Resolve a variable defined with an assignment (`\${a}=    Get Something`) inside a `WHILE` loop that starts with the loop options (`limit=`, `on_limit=`). Previously the options statement swallowed the following assignment line, so `${a}` became a non-top-level variable definition and references to it could not be resolved. Defining the variable with `VAR` or calling a keyword before it worked around the problem.

## [1.2.10.5]
### Added
- Resolve `VAR ... scope=TEST|SUITE|GLOBAL` variables across keywords and test cases. `GLOBAL` scoped `VAR` declarations from other files of the project are also offered in code completion.
- Add headless unit tests for the lexer, parser (AST) and PSI (variable resolution and completion).

### Fixed
- Parse inline Python evaluation `${{ 1 + 2 }}` as a single variable. Previously the trailing `}` was split off into a separate argument.
- Do not report inline Python evaluation `${{ ... }}` as an undefined variable. It is an expression, not a variable reference, so the "variable definition not found" inspection no longer flags it.
- Stop tokenizing the cells after control-flow reserved words as keyword calls. The arguments of `RETURN` and `EXCEPT`, the loop options of `WHILE` (`limit=`, `on_limit=`) and the value cells of `VAR` are now arguments. For example `limit=100` in `WHILE    True    limit=100` and `a` in `RETURN    a` used to be treated as undefined keyword calls.
- Recognize multiline `VAR` definitions using `...` continuation together with the `separator=` option.

### Changed
- Build with the IntelliJ Platform Gradle Plugin 2.x (targets PyCharm 2024.2, compiled with Java 17).

## [1.2.10.4]
### Added
- Show a documentation popup for user keywords defined in a `*** Keywords ***` section, in the same spirit as the Python plugin shows the signature and docstring of a Python function. Hovering a keyword now shows its name, its arguments (including default values), the `[Documentation]` text and the remaining bracket settings (`[Tags]`, `[Timeout]`, `[Setup]`, `[Teardown]`, `[Return]`). The new `RobotDocumentationProvider` is registered via the `lang.documentationProvider` extension point. Keywords imported from Python libraries are unaffected, since the Python plugin already documents them.
- Support the `Name`, `Test Tags`, `Task Tags` and `Keyword Tags` settings in the `*** Settings ***` section. Previously these lines were flagged as errors by the lexer. The new `SettingType` enum classifies every recognized setting and `Setting` now exposes `getType()`, `getValue()`, `getTags()`, `getMetadata()` and `getSuiteName()`.
- Use the custom suite name declared by the `Name` setting when running a suite: the run configuration now carries a `suiteName` and the Robot command line gets a matching `--suite` option. The name is read from the file at run time, so renaming the suite takes effect without recreating the configuration.
- Offer "Run with tag" for tags declared in the suite-level tag settings (`Test Tags`, `Task Tags`, `Keyword Tags`) in addition to the `[Tags]` bracket setting, for both the regular and the Pabot run actions.

### Fixed
- Recognize setting names case-insensitively, as Robot Framework does. `suite setup` used to be flagged as an error because the settings vocabulary was matched with a case-sensitive set.
- Recognize both the `Postcondition` and the `Post Condition` spellings of the `Suite` and `Test` postcondition settings. Only the former was accepted before, which made the latter an error.
- Stop reporting the condition of an `IF`, `ELSE IF` or `WHILE` statement as an undefined keyword. The condition was tokenized as a keyword call, so `IF    ${answer} == 42` produced a "keyword definition not found" error on the condition itself. The condition is now lexed as an argument and parsed as a statement of its own.
- Stop reporting a setup or teardown keyword given as a variable (e.g. `Suite Setup    ${SETUP}`) as an undefined keyword. Robot Framework explicitly allows the setup and teardown keyword to be a variable.
- Honor the `Name` setting when the suite path points at a directory: the settings of a directory suite live in its `__init__.robot` initialization file.

## [1.2.10.3]
### Fixed
- Show a "Multiple definitions found" chooser when a keyword call (`Run Keyword And Return Status`), an import name (`Library SomeName`), or a variable reference (`${SOME_VAR}`) resolves to more than one definition across attached SDKs, venvs, or imported resources. `RobotKeywordReference`, `RobotArgumentReference`, and `RobotVariableReference` are now poly-variant (`PsiPolyVariantReferenceBase`) and a new `RobotGotoDeclarationHandler` extension bridges them into IntelliJ 2024.2+'s modern Ctrl+Click pipeline so the chooser actually appears.
- Stop mis-resolving `Library DateTime` to the typeshed stub class `openpyxl.descriptors.base.DateTime` (or any other PyCharm-generated skeleton stub) when no real class is found. The Python class and module indices now skip auto-generated stubs in `python_stubs/`, `typeshed/stubs/`, `typeshed-fallback/`, and the IDE's bundled `helpers/typeshed/`, so resolution lands on the real `robot.libraries.DateTime` module instead.
- Promote the standard `robot.libraries.<Name>` module lookup to first priority in `RobotFileManager.findPython` and `findPythonAll`. Without this, the resolver could pick a non-robot class (e.g. `click.types.DateTime`) sharing the same short name as a standard Robot library.
- Register every candidate from a `Library X` import (not just the first one) as a keyword source. Previously `HeadingImpl.collectImportFiles` called `resolveImport` which collapses poly-variant references to a single result; now it calls `resolveImportAll` so two libraries sharing `X` actually feed the multi-resolution chooser for both the import line and the keyword calls inside the suite.
- Stop flagging keywords and variables that have multiple valid definitions as "definition not found". The `RobotKeywordNotFound` and `RobotVariableNotFound` inspections now call `multiResolve(false)` on poly-variant references and treat any non-empty result as "found", instead of relying on `resolve()` (which deliberately returns null on 2+ candidates to enable the chooser).

## [1.2.10.2]
### Fixed
- Fix issue #22
- Resolve BuiltIn (and other `robot.libraries.*`) keywords correctly on PyCharm 2026.x. Previous versions could pick a wrong `BuiltIn` class from a secondary SDK / venv shadow because `PythonResolver.findClass` iterated index results in a non-deterministic order and cached a null resolution; the new disambiguation prefers `robot.libraries.<Name>` via `PyClassNameIndex.findByQualifiedName`, falls back to a path-based tie-break on the containing file, and no longer poisons the negative-resolution cache on miss.

## [1.2.10.1]
### Fixed
- Fix issue #21

## [1.2.10]
### Added
- Support debug mode with both .robot and .py file
### Fixed
- Fix issue #21

## [1.2.9.2]
### Changed
- Optimize caching performance

## [1.2.9.1]
### Changed
- Optimize caching performance
- Optimize performance for finding keyword references

## [1.2.9]
### Added
- Support debug breakpoint in Robot file
- Enhance console output
- Support RF9.0 syntax
### Fixed
- Fix issue #20 https://github.com/trannghia190/robotframework-helper/issues/20
- Fix some deprecated API usage for compatibility with new version of IntelliJ IDEA
- Fix IDE Compatibility

## [1.2.8.3]
### Fixed
- Support ${CURDIR} in import path (https://github.com/trannghia190/robotframework-helper/issues/18)
- Fix some issues mention in https://github.com/trannghia190/robotframework-helper/issues/19

## [1.2.8.2]
### Fixed
- NPE when finding file
- Fix resolve python lib path and keyword with python path
- Fix resolve other file with python path

## [1.2.8.1]
### Fixed
- Fix issue https://github.com/trannghia190/robotframework-helper/issues/15 (Partial support VAR)
- Fix issue https://github.com/trannghia190/robotframework-helper/issues/16
- Fix issue https://github.com/trannghia190/robotframework-helper/issues/17 
- Fix issue when updating reference python file

## [1.2.8]
### Added
- Add --pythonpath config (https://github.com/trannghia190/robotframework-helper/issues/13)
- Allow to add additional path to resolve keyword references
### Changed
- Update UI components
- Support ANSI highlighter in console output (https://github.com/trannghia190/robotframework-helper/issues/12)
- Optimize keyword references finding performance
### Fixed
- Fix some bugs relate to run from keyword and resolve keyword references

## [1.2.7.5]
### Added
- Add Full Capitalize option for Keyword Name: Preferences -> Languages & Frameworks -> Robot Options -> Other -> Full Capitalize
### Fixed
- Fix issue https://github.com/trannghia190/robotframework-helper/issues/10

## [1.2.7.4]
### Fixed
- Fix issue https://github.com/trannghia190/robotframework-helper/issues/9

## [1.2.7.3]
### Fixed
- Compatible with IntelliJ IDEA 2024.2

## [1.2.7.2]
### Fixed
- Fix issue of Resource with absolute path on WinOS https://github.com/trannghia190/robotframework-helper/issues/8

## [1.2.7.1]
### Changed
- Change show result log button
### Fixed
- Fix some bugs of parsing template
- Fix bug of not changing params when run same test case

## [1.2.7]
### Added
- Support the test templates
- Support data driven style 

## [1.2.6]
### Added
- Show members in project view
### Changed
- Back to use python runner
### Fixed
- Compatible with IntelliJ IDEA 2024.1
- Support new heading format

## [1.2.5.4]
### Fixed
- Fix issue https://github.com/trannghia190/robotframework-helper/issues/4
- Fix issue https://github.com/trannghia190/robotframework-helper/issues/3
- Fix some issues relate to variable not found inspecting

## [1.2.5.2]
### Added
- Inlay hints for environment variable
### Fixed
- Syntax highlighting marks environment variables as "Variable definition not found"
- Wrong type highlighting variable definition using keyword
- Fix some errors happen when indexing file

## [1.2.5.1]
### Fixed
- Fix "'getId' is deprecated" error when installing with new version IDEA

## [1.2.5]
### Added
- Add Robot file type to File --> New
- Add Robot Run configuration
- Allow to edit run configuration 
### Fixed
- Correct run configuration name with multiple files

## [1.2.4]
### Added
- Run multiple selected files
- Run all test cases with name contain selected text
### Fixed
- Compatible IntelliJ IDEA Ultimate IU-233.8264.8 (2023.3 (eap))

## [1.2.3.1]
### Fixed
- Fix config for pabot

## [1.2.3]
### Added
- Support run with pabot
- Add run action to project view context menu
### Fixed
- Fix some small bugs

## [1.2.2]
### Added
- Add run suite line marker
- Add run for multiple profile
- Add output config
- Quick open log file: Add open in browser button in running console toolbar
- Run with tag
### Changed
- Store config at application level (**Will lose old configurations**)
### Fixed
- Fix for not show line marker for more than one test case heading
- Fix ElementAccessException

## [1.2.0.1]
### Fixed
- Fix run testcase contain special chars in name

## [1.2.0]
### Added
- Refactoring variables and keywords
- Spell check for keywords
- Add FOR, IF, TRY syntax template suggestion
### Changed
- Optimize cache & search file
### Fixed
- Fix NPE
- Fix run long keyword

## [1.1.0]
### Added
- support for Tasks
- add option to control whether you do findChildrenClass.
- add option to control when expand 2 spaces to 4 spaces when type
- add predefined variables configuration
### Changed
- optimize performance 
- space expand will be invoked for robot file only
- improve the lexical analyzer behaviour in variable table when type ${
- enable resolve variable which using extended variable syntax. e.g. ${var * 10 + 3}
- improve python lib search
### Fixed
- not regard ${123} ${-123} as variable
- solve Project Disposed exception when switch between projects
- fix bug of Library WITH NAME
- resolve exception if variable text is "${}"
- process FOR loop

## [1.0.1]
### Added
- Run using Robot Runner Plugin (if enabled)
- Add variable config 
### Changed
- Update execute command

## [0.0.2]
### Fixed
- Fix jump to file issue
- Fix incorrect find import file

## [0.0.1]
### Added
- Initial scaffold created from [IntelliJ Platform Plugin Template](https://github.com/JetBrains/intellij-platform-plugin-template)
