package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.Import;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordStatement;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceCollector;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceEntity;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReferenceBase;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * @author Scott Albertine
 */
public class RobotArgumentReference extends PsiReferenceBase<Argument> {

    public RobotArgumentReference(@NotNull Argument element) {
        super(element, false);
    }

    @Nullable
    @Override
    public PsiElement resolve() {
        PsiElement parent = getElement().getParent();
        PerformanceCollector debug = new PerformanceCollector((PerformanceEntity) getElement(), "resolve");
        // Check cache first
        String presentableText = getElement().getPresentableText();
        if(presentableText.contains("${CURDIR}")){
            presentableText = presentableText.replace("${CURDIR}", getElement().getContainingFile().getVirtualFile().getParent().getPath());
        }
        PsiElement cachedResult = RobotKeywordReference.keywordCache.get(presentableText.trim().toLowerCase());
        if (cachedResult != null && cachedResult.isValid()) {
            return cachedResult;
        }
        PsiElement result = null;
        // we only want to attempt to resolve a resource/library for the first argument
        if (parent instanceof Import) {
            PsiElement secondChild = getSecondChild(parent);
            if (secondChild == getElement()) {
                Import importElement = (Import) parent;
                if (importElement.isResource()) {
                    result = resolveResource(presentableText);
                } else if (importElement.isLibrary() || importElement.isVariables()) {
                    result = resolveLibrary(presentableText);
                }
            }
        } else if (parent instanceof KeywordStatement) {
            result = resolveKeyword(presentableText);
        }
        // Update cache
        if(result != null){
            RobotKeywordReference.keywordCache.put(presentableText.trim().toLowerCase(), result);
        }
        debug.complete();
        return result;
    }

    private static PsiElement getSecondChild(PsiElement element) {
        if (element == null) {
            return null;
        }
        PsiElement[] children = element.getChildren();
        return children.length > 0 ? children[0] : null;
    }

    private PsiElement resolveKeyword(String presentableText) {
        Argument element = getElement();
        // all files we import are based off the file we are currently in
        return ResolverUtils.resolveKeywordFromFile(presentableText, element.getContainingFile());
    }

    @Nullable
    private PsiElement resolveLibrary(String presentableText) {
        if(presentableText.endsWith(".yaml")){
            return RobotFileManager.findOtherFiles(getElement().getPresentableText(),
                    getElement().getProject(), getElement());
        }
        if(presentableText.endsWith(".robot")){
            return resolveResource(presentableText);
        }
        return RobotFileManager.findPython(presentableText,
                getElement().getProject(), getElement());
    }

    private PsiElement resolveResource(String presentableText) {
        return RobotFileManager.findRobot(presentableText,
                getElement().getProject(), getElement());
    }

    @NotNull
    @Override
    public Object[] getVariants() {
        return EMPTY_ARRAY;
    }
}
