package com.github.nghiatm.robotframeworkplugin.psi.element;

import com.intellij.lang.ASTNode;
import org.jetbrains.annotations.NotNull;

/**
 * @author mrubino
 */
public class BracketSettingImpl extends RobotPsiElementBase implements BracketSetting {

    private static final String ARGUMENTS = "[Arguments]";
    private static final String TEARDOWN = "[Teardown]";
    private static final String RETURN = "[Return]";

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
}