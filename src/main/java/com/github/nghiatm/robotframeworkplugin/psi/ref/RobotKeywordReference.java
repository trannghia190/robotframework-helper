package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinitionImpl;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceCollector;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceEntity;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

import static com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData.ResolutionCacheValue;

/**
 * @author mrubino
 */
public class RobotKeywordReference extends PsiReferenceBase<KeywordInvokable> {
    private static final String KEYWORD_CACHE_PREFIX = "keyword:";

    public RobotKeywordReference(@NotNull KeywordInvokable element) {
        super(element, false);
    }

    @Nullable
    @Override
    public PsiElement resolve() {
        KeywordInvokable element = getElement();
        String keyword = element.getPresentableText();
        PerformanceCollector debug = new PerformanceCollector((PerformanceEntity) element, "resolve");
        try {
            RobotProjectData projectData = RobotProjectData.getInstance(element.getProject());
            String cacheKey = buildCacheKey(element, keyword);
            ResolutionCacheValue cachedResult = projectData.getResolutionFromCache(cacheKey);
            if (cachedResult.isPresent()) {
                return cachedResult.getElement();
            }

            PsiElement result = ResolverUtils.resolveKeywordFromFile(keyword,
                    PsiManager.getInstance(element.getProject()).findFile(element.getContainingFile().getVirtualFile()));
            if (result instanceof KeywordDefinitionImpl) {
                ((KeywordDefinitionImpl) result).setKeywordRef(element);
            }
            // Only cache successful resolutions. Caching `null` would poison the
            // negative-resolution cache (see RobotProjectData.cacheResolution), making
            // the keyword permanently unresolvable until the user manually invalidates
            // caches — even after the underlying issue (e.g. Python SDK indexing on
            // 2026.x returning a stale `BuiltIn` class) is fixed by re-resolution.
            if (result != null) {
                projectData.cacheResolution(cacheKey, result);
            }
            return result;
        } catch (Exception e) {
            return null;
        } finally {
            debug.complete();
        }
    }

    @Override
    public PsiElement handleElementRename(@NotNull String newElementName) throws IncorrectOperationException {
        invalidateCache(getElement().getProject());
        return super.handleElementRename(newElementName);
    }

    @Override
    public PsiElement bindToElement(@NotNull PsiElement element) throws IncorrectOperationException {
        invalidateCache(getElement().getProject());
        return super.bindToElement(element);
    }

    public static void invalidateCache(Project project) {
        RobotProjectData.getInstance(project).clearResolutionCaches();
    }

    @NotNull
    static String buildCacheKey(@NotNull PsiElement element, @NotNull String text) {
        VirtualFile virtualFile = element.getContainingFile().getOriginalFile().getVirtualFile();
        String filePath = virtualFile == null ? null : virtualFile.getPath();
        String normalized = normalize(text);
        return RobotProjectData.getInstance(element.getProject())
                .buildScopedCacheKey(filePath, KEYWORD_CACHE_PREFIX + normalized);
    }

    @NotNull
    static String normalize(@NotNull String text) {
        return text.trim().toLowerCase(Locale.ROOT);
    }

    @NotNull
    @Override
    public Object[] getVariants() {
        return EMPTY_ARRAY;
    }
}
