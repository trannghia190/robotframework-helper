package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.psi.element.Variable;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiPolyVariantReferenceBase;
import com.intellij.psi.ResolveResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * @author Scott Albertine
 */
public class RobotVariableReference extends PsiPolyVariantReferenceBase<Variable> {

    public RobotVariableReference(@NotNull Variable element) {
        super(element, false);
    }

    /**
     * Returns every variable definition this reference could resolve to. Used by
     * IntelliJ's poly-variant navigation so that when a {@code ${VAR}} reference
     * could match more than one definition (e.g. the same variable declared in
     * Variables and Test Setup, or a variable defined in multiple imported
     * resources) the user gets the standard "Multiple definitions found" chooser
     * instead of silently jumping to whichever the resolver found first.
     */
    @NotNull
    @Override
    public ResolveResult[] multiResolve(boolean incompleteCode) {
        Variable variable = getElement();
        String text = variable.getPresentableText();
        PsiElement parent = variable.getParent();
        boolean allowGlobalVariables = RobotOptionsProvider.getInstance().allowGlobalVariables();

        Set<PsiElement> results = new LinkedHashSet<>();
        results.addAll(ResolverUtils.resolveAllVariablesFromStatement(text, parent, allowGlobalVariables));
        PsiFile file = variable.getContainingFile();
        results.addAll(ResolverUtils.resolveAllVariablesFromFile(text, file, variable));
        // GLOBAL scoped VAR statements are visible from any file in the project
        results.addAll(ResolverUtils.resolveAllGlobalVariablesFromProject(text, file.getProject()));

        if (results.isEmpty()) {
            return ResolveResult.EMPTY_ARRAY;
        }
        return PsiElementResolveResult.createResults(results);
    }

    /**
     * Single-resolution entry point. Returns the candidate only if it is unique,
     * otherwise {@code null} so the IDE falls back to {@link #multiResolve} and
     * shows the chooser. Kept for non-navigation callers (variable highlighting,
     * inline rename) that expect the legacy single-result contract.
     */
    @Nullable
    @Override
    public PsiElement resolve() {
        ResolveResult[] results = multiResolve(false);
        if (results.length == 1) {
            return results[0].getElement();
        }
        return null;
    }

    @NotNull
    @Override
    public Object[] getVariants() {
        return EMPTY_ARRAY;
    }
}
