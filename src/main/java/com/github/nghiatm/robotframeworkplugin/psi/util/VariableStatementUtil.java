package com.github.nghiatm.robotframeworkplugin.psi.util;

import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinition;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinitionId;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Helpers for Robot Framework 7.0 {@code VAR} statements:
 * <pre>VAR    ${name}    value    ...    scope=LOCAL|TEST|SUITE|GLOBAL    separator=xx</pre>
 * <p>
 * A {@code VAR} definition is recognized by the word right before it in the source text, which is
 * robust regardless of how the parser attaches whitespace tokens in the AST.
 */
public final class VariableStatementUtil {

    public static final String LOCAL = "LOCAL";
    public static final String TEST = "TEST";
    public static final String SUITE = "SUITE";
    public static final String GLOBAL = "GLOBAL";

    private VariableStatementUtil() {
    }

    /**
     * @return true when the given definition belongs to a {@code VAR} statement.
     */
    public static boolean isVarStatement(@NotNull VariableDefinition definition) {
        PsiFile file = definition.getContainingFile();
        if (file == null) {
            return false;
        }
        CharSequence text = file.getText();
        int index = definition.getTextRange().getStartOffset() - 1;
        while (index >= 0 && Character.isWhitespace(text.charAt(index))) {
            index--;
        }
        int end = index + 1;
        while (index >= 0 && !Character.isWhitespace(text.charAt(index))) {
            index--;
        }
        if (end <= index + 1) {
            return false;
        }
        return "VAR".equalsIgnoreCase(text.subSequence(index + 1, end).toString());
    }

    /**
     * @return {@link #TEST}, {@link #SUITE} or {@link #GLOBAL} for a {@code VAR} statement with a
     * non-local scope; {@code null} when the definition is not a {@code VAR} statement or its scope
     * is {@link #LOCAL}.
     */
    @Nullable
    public static String getNonLocalScope(@NotNull VariableDefinition definition) {
        if (!isVarStatement(definition)) {
            return null;
        }
        for (Argument argument : PsiTreeUtil.findChildrenOfType(definition, Argument.class)) {
            String text = argument.getPresentableText();
            if (text.regionMatches(true, 0, "scope=", 0, "scope=".length())) {
                String value = text.substring("scope=".length()).trim().toUpperCase(Locale.ROOT);
                if (TEST.equals(value) || SUITE.equals(value) || GLOBAL.equals(value)) {
                    return value;
                }
            }
        }
        return null;
    }

    @Nullable
    public static VariableDefinitionId getIdentifier(@NotNull VariableDefinition definition) {
        return PsiTreeUtil.findChildOfType(definition, VariableDefinitionId.class);
    }
}
