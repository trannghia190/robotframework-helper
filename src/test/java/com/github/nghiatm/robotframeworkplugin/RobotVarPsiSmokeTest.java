package com.github.nghiatm.robotframeworkplugin;

import com.github.nghiatm.robotframeworkplugin.ide.inspections.compilation.RobotInlinePythonAsKeyword;
import com.github.nghiatm.robotframeworkplugin.ide.inspections.compilation.RobotVariableNotFound;
import com.github.nghiatm.robotframeworkplugin.psi.element.RobotFile;
import com.github.nghiatm.robotframeworkplugin.psi.element.Variable;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinition;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinitionId;
import com.github.nghiatm.robotframeworkplugin.psi.util.VariableStatementUtil;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.Collection;
import java.util.List;

/**
 * PSI-level smoke tests for {@code VAR ... scope=...} parsing and recognition.
 */
public class RobotVarPsiSmokeTest extends BasePlatformTestCase {

    private VariableDefinition parseSingleVar(String line) {
        myFixture.configureByText("a.robot", "*** Keywords ***\nK\n    " + line + "\n");
        RobotFile file = (RobotFile) myFixture.getFile();
        Collection<VariableDefinition> definitions = PsiTreeUtil.findChildrenOfType(file, VariableDefinition.class);
        assertEquals(1, definitions.size());
        return definitions.iterator().next();
    }

    public void testVarScopeParsed() {
        VariableDefinition definition = parseSingleVar("VAR    ${TEST}    v    scope=SUITE");
        assertTrue(VariableStatementUtil.isVarStatement(definition));
        assertEquals("SUITE", VariableStatementUtil.getNonLocalScope(definition));
        VariableDefinitionId id = VariableStatementUtil.getIdentifier(definition);
        assertNotNull(id);
        assertEquals("${TEST}", id.getText());
    }

    public void testVarLocalScopeIsNull() {
        VariableDefinition definition = parseSingleVar("VAR    ${LOCAL}    v");
        assertTrue(VariableStatementUtil.isVarStatement(definition));
        assertNull(VariableStatementUtil.getNonLocalScope(definition));
    }

    public void testPlainAssignmentIsNotVarStatement() {
        myFixture.configureByText("a.robot", "*** Keywords ***\nK\n    ${x} =    Set Variable    1\n");
        RobotFile file = (RobotFile) myFixture.getFile();
        Collection<VariableDefinition> definitions = PsiTreeUtil.findChildrenOfType(file, VariableDefinition.class);
        assertFalse(definitions.isEmpty());
        assertFalse(VariableStatementUtil.isVarStatement(definitions.iterator().next()));
    }

    public void testSuiteScopeVarResolvesFromAnotherKeyword() {
        myFixture.configureByText("a.robot",
                "*** Keywords ***\n"
                        + "K1\n    VAR    ${X}    v    scope=SUITE\n"
                        + "K2\n    Log    ${X}\n");
        Variable reference = findVariableReference("${X}");
        assertNotNull("reference should exist", reference);
        assertTrue("SUITE scoped VAR must resolve from another keyword", resolvesToAnything(reference));
    }

    public void testTestScopeVarDoesNotResolveFromAnotherTestCase() {
        myFixture.configureByText("a.robot",
                "*** Test Cases ***\n"
                        + "A\n    VAR    ${X}    v    scope=TEST\n"
                        + "B\n    Log    ${X}\n");
        Variable reference = findVariableReference("${X}");
        assertNotNull("reference should exist", reference);
        assertFalse("TEST scoped VAR must not leak into another test case", resolvesToAnything(reference));
    }

    public void testGlobalVarFromAnotherFileAppearsInCompletion() {
        myFixture.addFileToProject("globals.robot",
                "*** Keywords ***\n"
                        + "G\n    VAR    ${GLOBAL_X}    v    scope=GLOBAL\n");
        myFixture.configureByText("a.robot",
                "*** Keywords ***\n"
                        + "K\n    Log    ${<caret>}\n");
        myFixture.completeBasic();
        List<String> lookup = myFixture.getLookupElementStrings();
        assertNotNull("completion should produce variants", lookup);
        assertTrue("GLOBAL var from another file should be offered: " + lookup,
                lookup.contains("${GLOBAL_X}"));
    }

    public void testInlinePythonNotReportedAsUndefinedVariable() {
        myFixture.configureByText("a.robot",
                "*** Keywords ***\nK\n    Log    ${{ 1 + 2 }}\n");
        RobotFile file = (RobotFile) myFixture.getFile();
        Variable variable = PsiTreeUtil.findChildOfType(file, Variable.class);
        assertNotNull("inline python should be a Variable PSI element", variable);
        assertTrue("inline python must not be reported as an undefined variable",
                new RobotVariableNotFound().skip(variable, false, null));
    }

    public void testInlinePythonWithInnerReferenceIsNotNestedVariable() {
        // ${{ str(${i}) }} is a single inline-python variable; the ${i} inside
        // the expression must not make it look like a nested variable.
        myFixture.configureByText("a.robot",
                "*** Keywords ***\nK\n    Log    ${{ str(${i}) }}\n");
        RobotFile file = (RobotFile) myFixture.getFile();
        Variable pythonVariable = null;
        for (Variable variable : PsiTreeUtil.findChildrenOfType(file, Variable.class)) {
            if (variable.getText().startsWith("${{")) {
                pythonVariable = variable;
            }
        }
        assertNotNull("inline python variable should exist", pythonVariable);
        assertFalse("inline python with an inner reference must not be 'nested'",
                pythonVariable.isNested());
    }

    public void testAssignmentInsideWhileLoopResolves() {
        // The ${a}= assignment follows the WHILE loop options (limit=, on_limit=).
        // The options must not swallow the assignment, so ${a} in the IF must
        // resolve to it.
        myFixture.configureByText("a.robot",
                "*** Test Cases ***\nT\n"
                        + "    WHILE    True    limit=100    on_limit=pass\n"
                        + "        ${a}=    Set Variable    1\n"
                        + "        ${b}=    Set Variable    2\n"
                        + "        IF    ${a} == ${b}\n"
                        + "            RETURN\n"
                        + "        END\n"
                        + "    END\n");
        Variable reference = findVariableReference("${a}");
        assertNotNull("${a} reference should exist", reference);
        assertTrue("${a} must resolve to its assignment inside the WHILE loop",
                resolvesToAnything(reference));
    }

    public void testTypedVariableReferenceResolves() {
        // ${answer: int} declares variable `answer` of type int; a reference to
        // ${answer} must resolve to it.
        myFixture.configureByText("a.robot",
                "*** Test Cases ***\nT\n"
                        + "    ${answer: int}=    Set Variable    42\n"
                        + "    Log    ${answer}\n");
        Variable reference = findVariableReference("${answer}");
        assertNotNull("${answer} reference should exist", reference);
        assertTrue("${answer} must resolve to ${answer: int}", resolvesToAnything(reference));
    }

    public void testInlinePythonAsKeywordIsFlagged() {
        // ${a}=    ${{ 1 + 2 }} uses inline Python where a keyword name is expected;
        // Robot Framework fails with "Keyword name cannot be empty".
        myFixture.configureByText("a.robot",
                "*** Test Cases ***\nT\n    ${a}=    ${{ 1 + 2 }}\n");
        Variable python = findInlinePythonVariable();
        assertNotNull("inline python variable should exist", python);
        assertFalse("inline Python in keyword position must be flagged",
                new RobotInlinePythonAsKeyword().skip(python, false, null));
    }

    public void testInlinePythonAsKeywordArgumentIsNotFlagged() {
        // Here ${{ ... }} is an argument of "Set Variable", not the keyword name.
        myFixture.configureByText("a.robot",
                "*** Test Cases ***\nT\n    ${a}=    Set Variable    ${{ 1 + 2 }}\n");
        Variable python = findInlinePythonVariable();
        assertNotNull("inline python variable should exist", python);
        assertTrue("inline Python as a keyword argument must not be flagged",
                new RobotInlinePythonAsKeyword().skip(python, false, null));
    }

    public void testInlinePythonInVarStatementIsNotFlagged() {
        // VAR    ${a}    ${{ ... }} is the valid way to assign a computed value.
        myFixture.configureByText("a.robot",
                "*** Test Cases ***\nT\n    VAR    ${a}    ${{ 1 + 2 }}\n");
        Variable python = findInlinePythonVariable();
        assertNotNull("inline python variable should exist", python);
        assertTrue("inline Python in a VAR value must not be flagged",
                new RobotInlinePythonAsKeyword().skip(python, false, null));
    }

    public void testInlinePythonInIfConditionIsNotFlagged() {
        // An inline Python expression is valid as an IF condition.
        myFixture.configureByText("a.robot",
                "*** Test Cases ***\nT\n    IF    ${{ 1 + 2 }} > 1\n        Log    hi\n    END\n");
        Variable python = findInlinePythonVariable();
        assertNotNull("inline python variable should exist", python);
        assertTrue("inline Python in an IF condition must not be flagged",
                new RobotInlinePythonAsKeyword().skip(python, false, null));
    }

    public void testInlinePythonAssignmentInWhileLoopFlagsEachLine() {
        // The exact reported case: three assignment lines whose "value" is inline
        // Python, which robot rejects with "Keyword name cannot be empty".
        myFixture.configureByText("a.robot",
                "*** Test Cases ***\n"
                        + "Test case 2\n"
                        + "    Log to console    test case 2\n"
                        + "    WHILE    True    limit=100    on_limit=pass\n"
                        + "        ${a:int}=    ${{ 1 + 2 }}\n"
                        + "        ${b}=    ${{ 1 + 2 }}\n"
                        + "        ${a: int}=      ${{ 1 + 2 }}\n"
                        + "        IF    ${a} == ${b}\n"
                        + "            RETURN\n"
                        + "        END\n"
                        + "    END\n");
        RobotFile file = (RobotFile) myFixture.getFile();
        RobotInlinePythonAsKeyword inspection = new RobotInlinePythonAsKeyword();
        int flagged = 0;
        for (Variable variable : PsiTreeUtil.findChildrenOfType(file, Variable.class)) {
            if (variable.getText().startsWith("${{") && !inspection.skip(variable, false, null)) {
                flagged++;
            }
        }
        assertEquals("all three inline-Python assignments must be flagged", 3, flagged);
    }

    private Variable findInlinePythonVariable() {
        RobotFile file = (RobotFile) myFixture.getFile();
        for (Variable variable : PsiTreeUtil.findChildrenOfType(file, Variable.class)) {
            if (variable.getText().startsWith("${{")) {
                return variable;
            }
        }
        return null;
    }

    private Variable findVariableReference(String text) {
        RobotFile file = (RobotFile) myFixture.getFile();
        for (Variable variable : PsiTreeUtil.findChildrenOfType(file, Variable.class)) {
            if (text.equals(variable.getPresentableText())) {
                return variable;
            }
        }
        return null;
    }

    private static boolean resolvesToAnything(Variable variable) {
        PsiReference reference = variable.getReference();
        if (reference == null) {
            return false;
        }
        if (reference instanceof PsiPolyVariantReference) {
            return ((PsiPolyVariantReference) reference).multiResolve(false).length > 0;
        }
        return reference.resolve() != null;
    }
}
