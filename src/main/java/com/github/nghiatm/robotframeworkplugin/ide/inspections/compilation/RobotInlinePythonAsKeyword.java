package com.github.nghiatm.robotframeworkplugin.ide.inspections.compilation;

import com.github.nghiatm.robotframeworkplugin.RobotBundle;
import com.github.nghiatm.robotframeworkplugin.ide.inspections.SimpleRobotInspection;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.Variable;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinition;
import com.github.nghiatm.robotframeworkplugin.psi.util.VariableStatementUtil;
import com.intellij.codeInspection.LocalInspectionToolSession;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

/**
 * Reports an inline Python expression ({@code ${{ ... }}}) used as the value cell
 * of a plain variable assignment such as {@code ${a}=    ${{ 1 + 2 }}}.
 * <p>
 * In Robot Framework the cell after {@code ${a}=} is the name of the keyword to
 * run, not a value. An inline Python expression evaluates to a value, so such a
 * line fails at run time with "Keyword name cannot be empty." To assign a computed
 * value use {@code VAR    ${a}    ${{ ... }}} or {@code ${a}=    Set Variable    ${{ ... }}}.
 * <p>
 * The {@code VAR} syntax and inline Python used as a keyword argument or as a
 * condition ({@code IF}, {@code WHILE}) are valid and are not reported.
 */
public class RobotInlinePythonAsKeyword extends SimpleRobotInspection {

    @Nls
    @NotNull
    @Override
    public String getDisplayName() {
        return RobotBundle.message("INSP.NAME.inlinePython.keyword");
    }

    @Override
    public boolean skip(PsiElement element) {
        return skip(element, false, null);
    }

    @Override
    public boolean skip(PsiElement element, boolean isOnTheFly, LocalInspectionToolSession session) {
        if (!(element instanceof Variable)) {
            return true;
        }
        if (!element.getText().startsWith("${{")) {
            return true;
        }
        // Must be a direct value cell: Variable -> Argument -> VariableDefinition.
        PsiElement argument = element.getParent();
        if (!(argument instanceof Argument)) {
            return true;
        }
        PsiElement statement = argument.getParent();
        if (!(statement instanceof VariableDefinition)) {
            return true;
        }
        // VAR    ${a}    ${{ ... }} is the valid way to assign a computed value.
        if (VariableStatementUtil.isVarStatement((VariableDefinition) statement)) {
            return true;
        }
        return false;
    }

    @Override
    public String getMessage() {
        return RobotBundle.message("INSP.inlinePython.keyword");
    }

    @NotNull
    @Override
    protected String getGroupNameKey() {
        return "INSP.GROUP.compilation";
    }
}
