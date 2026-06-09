package com.github.nghiatm.robotframeworkplugin.ide.inspections;

import com.intellij.codeInspection.LocalInspectionToolSession;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import org.jetbrains.annotations.NotNull;

/**
 * @author mrubino
 * @since 2014-06-07
 */
public class SimpleInspectionVisitor extends PsiElementVisitor {

    private final ProblemsHolder holder;
    private final SimpleInspection context;
    private final boolean isOnTheFly;
    private final LocalInspectionToolSession session;

    public SimpleInspectionVisitor(ProblemsHolder holder, SimpleInspection context,
                                   boolean isOnTheFly, @NotNull LocalInspectionToolSession session) {
        this.holder = holder;
        this.context = context;
        this.isOnTheFly = isOnTheFly;
        this.session = session;
    }

    @Override
    public void visitElement(PsiElement element) {
        if (this.context.skip(element, isOnTheFly, session)) {
            return;
        }

        // TODO: the refactor
        this.holder.registerProblem(element, this.context.getMessage());
    }
}
