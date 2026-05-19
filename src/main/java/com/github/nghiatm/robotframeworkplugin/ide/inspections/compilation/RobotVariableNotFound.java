package com.github.nghiatm.robotframeworkplugin.ide.inspections.compilation;

import com.github.nghiatm.robotframeworkplugin.RobotBundle;
import com.github.nghiatm.robotframeworkplugin.ide.inspections.SimpleRobotInspection;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.BracketSetting;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordStatement;
import com.github.nghiatm.robotframeworkplugin.psi.element.Variable;
import com.github.nghiatm.robotframeworkplugin.psi.util.RobotUtil;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author mrubino
 * @since 2014-06-18
 */
public class RobotVariableNotFound extends SimpleRobotInspection {

    @Nls
    @NotNull
    @Override
    public String getDisplayName() {
        return RobotBundle.message("INSP.NAME.variable.undefined");
    }

    @Override
    public boolean skip(PsiElement element) {
        String systemEnvVariablePattern = "%\\{(.*)\\}";
        if (!(element instanceof Variable)) {
            return true;
        }

        Variable variable = (Variable) element;
        if (StringUtils.isNotEmpty(element.getText())) {
            try {
                if (RobotUtil.isChildOf(element, BracketSetting.class)) {
                    return true;
                }
            } catch (Exception ignored) {
            }

            Pattern variablePattern = Pattern.compile(systemEnvVariablePattern);
            Matcher matcher = variablePattern.matcher(element.getText().trim());
            if (matcher.find()) {
                String variableName = matcher.group(1);
                if (StringUtils.isNotEmpty(variableName) && StringUtils.isNotEmpty(System.getenv(variableName))) {
                    return true;
                }
            }
        }

        if (variable.isNested()) {
            return true;
        }

        PsiElement argumentOrContainer = element.getParent();
        PsiElement container = argumentOrContainer;
        if (container instanceof Argument) {
            container = container.getParent();
        }
        if (container instanceof KeywordStatement) {
            if (((KeywordStatement) container).getGlobalVariable() != null && argumentOrContainer instanceof Argument) {
                List<Argument> arguments = ((KeywordStatement) container).getArguments();
                if (arguments.size() > 1 && argumentOrContainer == arguments.get(0)) {
                    return true;
                }
            }
        }

        PsiReference reference = element.getReference();
        return reference != null && reference.resolve() != null;
    }

    @Override
    public String getMessage() {
        return RobotBundle.message("INSP.variable.undefined");
    }

    @NotNull
    @Override
    protected String getGroupNameKey() {
        return "INSP.GROUP.compilation";
    }
}
