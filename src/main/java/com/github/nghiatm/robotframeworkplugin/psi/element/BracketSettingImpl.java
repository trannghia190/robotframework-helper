package com.github.nghiatm.robotframeworkplugin.psi.element;

import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * @author mrubino
 */
public class BracketSettingImpl extends RobotPsiElementBase implements BracketSetting {

    private static final String ARGUMENTS = "[Arguments]";
    private static final String TEARDOWN = "[Teardown]";
    private static final String RETURN = "[Return]";
    private static final String DOCUMENTATION = "[Documentation]";
    private static final String TAGS = "[Tags]";
    private static final String TIMEOUT = "[Timeout]";
    private static final String SETUP = "[Setup]";

    public BracketSettingImpl(@NotNull final ASTNode node) {
        super(node);
    }

    @Override
    public boolean isArguments() {
        // TODO: better OO
        return ARGUMENTS.equalsIgnoreCase(getPresentableText());
    }

    @Override
    public boolean isTeardown() {
        // TODO: better OO
        return TEARDOWN.equalsIgnoreCase(getPresentableText());
    }

    @Override
    public boolean isReturn() {
        // TODO: better OO
        return RETURN.equalsIgnoreCase(getPresentableText());
    }

    @Override
    public boolean isDocumentation() {
        return DOCUMENTATION.equalsIgnoreCase(getPresentableText());
    }

    @Override
    public boolean isTags() {
        return TAGS.equalsIgnoreCase(getPresentableText());
    }

    @Override
    public boolean isTimeout() {
        return TIMEOUT.equalsIgnoreCase(getPresentableText());
    }

    @Override
    public boolean isSetup() {
        return SETUP.equalsIgnoreCase(getPresentableText());
    }

    @NotNull
    @Override
    public List<String> getValues() {
        List<String> results = new ArrayList<>();
        for (PsiElement child : getChildren()) {
            if (child instanceof Argument) {
                String text = child.getText();
                if (text != null && !text.trim().isEmpty()) {
                    results.add(text.trim());
                }
            }
        }
        return results.isEmpty() ? Collections.emptyList() : results;
    }
}
