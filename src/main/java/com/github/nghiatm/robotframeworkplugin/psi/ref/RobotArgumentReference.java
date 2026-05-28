package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.Import;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordStatement;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceCollector;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceEntity;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReferenceBase;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import static com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData.ResolutionCacheValue;

/**
 * @author Scott Albertine
 */
public class RobotArgumentReference extends PsiReferenceBase<Argument> {
    private static final String ARGUMENT_CACHE_PREFIX = "argument:";

    public RobotArgumentReference(@NotNull Argument element) {
        super(element, false);
    }

    @Nullable
    @Override
    public PsiElement resolve() {
        PsiElement parent = getElement().getParent();
        PerformanceCollector debug = new PerformanceCollector((PerformanceEntity) getElement(), "resolve");
        String presentableText = getElement().getPresentableText();
        if (presentableText.contains("${CURDIR}")) {
            presentableText = presentableText.replace("${CURDIR}", getElement().getContainingFile().getVirtualFile().getParent().getPath());
        }
        RobotProjectData projectData = RobotProjectData.getInstance(getElement().getProject());
        String cacheKey = buildCacheKey(presentableText);
        ResolutionCacheValue cachedResult = projectData.getResolutionFromCache(cacheKey);
        if (cachedResult.isPresent()) {
            return cachedResult.getElement();
        }

        PsiElement result = null;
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
        projectData.cacheResolution(cacheKey, result);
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
        return ResolverUtils.resolveKeywordFromFile(presentableText, getElement().getContainingFile());
    }

    @Nullable
    private PsiElement resolveLibrary(String presentableText) {
        if (presentableText.endsWith(".yaml")) {
            return RobotFileManager.findOtherFiles(getElement().getPresentableText(),
                    getElement().getProject(), getElement());
        }
        if (presentableText.endsWith(".robot")) {
            return resolveResource(presentableText);
        }
        return RobotFileManager.findPython(presentableText,
                getElement().getProject(), getElement());
    }

    private PsiElement resolveResource(String presentableText) {
        return RobotFileManager.findRobot(presentableText,
                getElement().getProject(), getElement());
    }

    private String buildCacheKey(String presentableText) {
        VirtualFile virtualFile = getElement().getContainingFile().getOriginalFile().getVirtualFile();
        String filePath = virtualFile == null ? null : virtualFile.getPath();
        return RobotProjectData.getInstance(getElement().getProject())
                .buildScopedCacheKey(filePath, ARGUMENT_CACHE_PREFIX + RobotKeywordReference.normalize(presentableText));
    }

    @NotNull
    @Override
    public Object[] getVariants() {
        return EMPTY_ARRAY;
    }
}
