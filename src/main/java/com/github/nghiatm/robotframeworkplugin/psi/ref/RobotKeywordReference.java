package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinitionImpl;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceCollector;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceEntity;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiPolyVariantReferenceBase;
import com.intellij.psi.ResolveResult;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

import static com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData.ResolutionCacheValue;

/**
 * @author mrubino
 */
public class RobotKeywordReference extends PsiPolyVariantReferenceBase<KeywordInvokable> {
    private static final String KEYWORD_CACHE_PREFIX = "keyword:";

    public RobotKeywordReference(@NotNull KeywordInvokable element) {
        super(element, false);
    }

    /**
     * Returns every PSI element this reference may resolve to. When more than one
     * match is found, IntelliJ's standard navigation handler shows the
     * "Multiple definitions found" chooser so the user can pick the intended one
     * (e.g. when two Python libraries expose the same keyword name, or when a
     * BuiltIn keyword shadows a user-defined one). When there is exactly one
     * match, the inherited {@link PsiPolyVariantReferenceBase#resolve()} returns
     * it directly. When there are zero matches, both {@link #resolve()} and the
     * inherited navigation return null.
     */
    @NotNull
    @Override
    public ResolveResult[] multiResolve(boolean incompleteCode) {
        KeywordInvokable element = getElement();
        String keyword = element.getPresentableText();
        PerformanceCollector debug = new PerformanceCollector((PerformanceEntity) element, "multiResolve");
        try {
            RobotProjectData projectData = RobotProjectData.getInstance(element.getProject());
            String cacheKey = buildCacheKey(element, keyword);
            ResolutionCacheValue cachedResult = projectData.getResolutionFromCache(cacheKey);
            if (cachedResult.isPresent()) {
                PsiElement cached = cachedResult.getElement();
                return cached == null
                        ? ResolveResult.EMPTY_ARRAY
                        : PsiElementResolveResult.createResults(cached);
            }

            PsiFile containingFile = PsiManager.getInstance(element.getProject())
                    .findFile(element.getContainingFile().getVirtualFile());
            List<PsiElement> results = ResolverUtils.resolveAllKeywordsFromFile(keyword, containingFile);
            // Mark every resolved keyword as having this invokable as its back-reference,
            // matching the original single-resolution behavior.
            for (PsiElement result : results) {
                if (result instanceof KeywordDefinitionImpl) {
                    ((KeywordDefinitionImpl) result).setKeywordRef(element);
                }
            }
            if (results.isEmpty()) {
                // Same null-poisoning guard as the previous resolve(): do NOT cache
                // the absence, otherwise the next attempt would return null from
                // the negative cache even after the underlying issue is fixed.
                return ResolveResult.EMPTY_ARRAY;
            }
            // Cache the unique match only. When there are multiple, fall through to
            // the inherited resolve() so the chooser can fire every time and the
            // call doesn't store a possibly-stale snapshot.
            if (results.size() == 1) {
                projectData.cacheResolution(cacheKey, results.get(0));
            }
            return PsiElementResolveResult.createResults(results);
        } catch (Exception e) {
            return ResolveResult.EMPTY_ARRAY;
        } finally {
            debug.complete();
        }
    }

    /**
     * Single-resolution entry point. Mirrors the original behavior: returns the
     * unique match when exactly one exists, otherwise {@code null} so the IDE falls
     * through to {@link #multiResolve} and shows its standard "Multiple definitions
     * found" chooser. We do NOT call {@code super.resolve()} because that path
     * bypasses the {@code setKeywordRef} side-effect we still need for callers
     * other than navigation (find usages, variable highlighting, …).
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
