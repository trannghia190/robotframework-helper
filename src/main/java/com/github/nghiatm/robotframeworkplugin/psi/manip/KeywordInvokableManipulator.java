package com.github.nghiatm.robotframeworkplugin.psi.manip;

import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.util.ExtRobotPsiUtils;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.AbstractElementManipulator;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;

/**
 * @author nghiatm
 */
public class KeywordInvokableManipulator extends AbstractElementManipulator<KeywordInvokable> {

    @Override
    public KeywordInvokable handleContentChange(@NotNull KeywordInvokable element, @NotNull TextRange range,
                                                String newContent) throws IncorrectOperationException {
        KeywordInvokable newElement = new ExtRobotPsiUtils(element).createKeyword(newContent);
        assert newElement!=null;
        element.getNode().getTreeParent().replaceChild(element.getNode(), newElement.getNode());
        return element;
    }
}
