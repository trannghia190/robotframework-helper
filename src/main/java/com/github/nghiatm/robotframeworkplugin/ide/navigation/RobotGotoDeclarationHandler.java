package com.github.nghiatm.robotframeworkplugin.ide.navigation;

import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.Import;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.element.Variable;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Bridges the Robot Framework language's {@link PsiReference}-based navigation to
 * IntelliJ's modern Ctrl+Click pipeline. In IntelliJ Platform 2024.2 and newer,
 * the IDE no longer falls through to {@code PsiReference.resolve()} for the
 * Ctrl+Click hot path — it consults the {@code GotoDeclarationHandler} extension
 * point first. Without this handler, our poly-variant
 * {@link PsiPolyVariantReference}-based refs (keyword calls, library imports,
 * variable references) silently get a single-target navigation: the IDE picks
 * whichever element the platform's own machinery returns and never surfaces the
 * "Multiple definitions found" chooser, even when {@code multiResolve(false)}
 * returns two or more candidates.
 * <p>
 * Implementation:
 * <ol>
 *   <li>Walk up from the leaf PSI element to the nearest
 *       {@link KeywordInvokable}, {@link Argument}, {@link Variable}, or
 *       {@link Import}. For {@code Import} we drill into the first argument
 *       (e.g. the {@code DateTime} token inside {@code Library DateTime}) so
 *       that a click on the {@code Library} keyword still resolves to the
 *       imported Python file.</li>
 *   <li>Call {@code .getReference().multiResolve(false)} on that element.</li>
 *   <li>Return the non-null resolved elements as a {@code PsiElement[]}.</li>
 * </ol>
 * Returning {@code PsiElement.EMPTY_ARRAY} (never {@code null}) on a miss lets
 * the IDE fall through cleanly to the next handler instead of treating us as
 * authoritative. The standard platform chooser fires automatically when the
 * returned array has two or more elements; a single element navigates
 * directly; zero elements defers to other handlers.
 */
public class RobotGotoDeclarationHandler implements GotoDeclarationHandler {

    @Override
    public PsiElement @NotNull [] getGotoDeclarationTargets(@NotNull PsiElement sourceElement, int offset, @NotNull Editor editor) {
        PsiReference reference = findPolyVariantReference(sourceElement);
        if (reference == null) {
            return PsiElement.EMPTY_ARRAY;
        }
        ResolveResult[] results = ((PsiPolyVariantReference) reference).multiResolve(false);
        if (results.length == 0) {
            return PsiElement.EMPTY_ARRAY;
        }
        PsiElement[] targets = new PsiElement[results.length];
        int count = 0;
        for (ResolveResult result : results) {
            PsiElement element = result.getElement();
            if (element != null) {
                targets[count++] = element;
            }
        }
        if (count == 0) {
            return PsiElement.EMPTY_ARRAY;
        }
        if (count == targets.length) {
            return targets;
        }
        // Trim trailing nulls when some results were null.
        PsiElement[] trimmed = new PsiElement[count];
        System.arraycopy(targets, 0, trimmed, 0, count);
        return trimmed;
    }

    @Override
    public @Nullable String getActionText(@NotNull DataContext context) {
        // Returning null means the IDE uses its default "Go to declaration" label.
        return null;
    }

    /**
     * Walks up the PSI tree from {@code leaf} to the first ancestor that owns one
     * of our poly-variant references, then returns it. Returns {@code null} if no
     * such ancestor exists (e.g. the click landed on a comment or other token
     * outside our poly-variant set).
     */
    @Nullable
    private static PsiReference findPolyVariantReference(@NotNull PsiElement leaf) {
        PsiElement anchor = PsiTreeUtil.getParentOfType(leaf, KeywordInvokable.class, Argument.class, Variable.class, Import.class);
        if (anchor == null) {
            return null;
        }
        // For an Import, the poly-variant reference lives on the argument
        // (e.g. `DateTime` inside `Library DateTime`), not on the import line
        // itself. Without this drill-down, a click on the `Library` keyword
        // token (or its surrounding whitespace) would return EMPTY_ARRAY and
        // the IDE would fall through to its default behavior — which on 2025.1+
        // with multiple SDKs / skeleton stubs often lands on a misleading
        // fallback file (e.g. a 5-char stub like `clien.pyi`) instead of the
        // actual robot.libraries.DateTime module. Routing the navigation through
        // the argument's reference keeps the correct target on top of the
        // chooser regardless of where on the import line the user clicked.
        if (anchor instanceof Import) {
            Import importElement = (Import) anchor;
            Argument firstArgument = PsiTreeUtil.findChildOfType(importElement, Argument.class);
            if (firstArgument != null) {
                anchor = firstArgument;
            }
        }
        // Re-resolve from the anchor itself in case the leaf was a deeper token
        // (e.g. the inner identifier of a multi-word keyword) that the parent's
        // getReference() would not have considered.
        PsiReference reference = anchor.getReference();
        if (reference instanceof PsiPolyVariantReference) {
            return reference;
        }
        // For argument and variable elements, the reference lives on the element
        // itself. The walk above already targeted the right PSI type, so a
        // non-poly variant here means there is no poly-variant reference to
        // expose — return null and let the next handler run.
        return null;
    }
}
