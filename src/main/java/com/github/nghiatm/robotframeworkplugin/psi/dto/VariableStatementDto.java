package com.github.nghiatm.robotframeworkplugin.psi.dto;

import com.github.nghiatm.robotframeworkplugin.psi.element.Heading;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinition;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.Nullable;

/**
 * A variable created by a Robot Framework 7.0 {@code VAR} statement with a non {@code LOCAL} scope.
 * <p>
 * {@code LOCAL} variables (the default) are resolved inside their own keyword by
 * {@link com.github.nghiatm.robotframeworkplugin.psi.ref.ResolverUtils#resolveAllVariablesFromStatement}.
 */
public class VariableStatementDto extends VariableDto {

    public static final String LOCAL = "LOCAL";
    public static final String TEST = "TEST";
    public static final String SUITE = "SUITE";
    public static final String GLOBAL = "GLOBAL";

    private final String scope;
    private final PsiElement definition;

    /**
     * @param reference  the name identifier of the definition ({@code ${name}}).
     * @param name       the variable name as written, e.g. {@code ${name}}.
     * @param scope      one of {@link #TEST}, {@link #SUITE} or {@link #GLOBAL}.
     * @param definition the enclosing keyword/test-case definition (used for {@code TEST} scope).
     */
    public VariableStatementDto(PsiElement reference, String name, String scope, @Nullable PsiElement definition) {
        super(reference, name, null);
        this.scope = scope;
        this.definition = definition;
    }

    public boolean isGlobal() {
        return GLOBAL.equals(scope);
    }

    @Override
    public boolean isInScope(@Nullable PsiElement position) {
        if (position == null || !TEST.equals(scope)) {
            // SUITE and GLOBAL are visible from anywhere in the suite/file
            return true;
        }
        if (definition == null) {
            return false;
        }
        Heading heading = PsiTreeUtil.getParentOfType(position, Heading.class);
        if (heading != null && heading.containsTestCases()) {
            // a TEST scoped variable is only visible inside the test case it was defined in
            return PsiTreeUtil.getParentOfType(position, KeywordDefinition.class) == definition;
        }
        // inside a user keyword or a resource: it may be invoked from the defining test case
        return true;
    }
}
