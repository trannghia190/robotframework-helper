package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinitionImpl;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceCollector;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceEntity;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * @author mrubino
 */
public class RobotKeywordReference extends PsiReferenceBase<KeywordInvokable> {
    // Cache mapping from KeywordInvokable to PsiElement
    public static final Map<String, PsiElement> keywordCache = new WeakHashMap<>();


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
            // Check cache first
            PsiElement cachedResult = keywordCache.get(keyword.trim().toLowerCase());
            if (cachedResult != null && cachedResult.isValid()) {
                return cachedResult;
            }

            PsiElement result = ResolverUtils.resolveKeywordFromFile(keyword,  PsiManager.getInstance(element.getProject()).findFile(element.getContainingFile().getVirtualFile()) );
            if (result instanceof KeywordDefinitionImpl) {
                ((KeywordDefinitionImpl) result).setKeywordRef(element);
            }
            // Update cache
            if(result != null){
                keywordCache.put(keyword.trim().toLowerCase(), result);
            }
            return result;
        } catch (Exception e) {
            // Optionally log the error or handle it appropriately
            return null;
        } finally {
            debug.complete();
        }
    }

    @Override
    public PsiElement handleElementRename(@NotNull String newElementName) throws IncorrectOperationException {
        // Invalidate cache on rename
        keywordCache.remove(getElement().getPresentableText().trim().toLowerCase());
        return super.handleElementRename(newElementName);
    }

    @Override
    public PsiElement bindToElement(@NotNull PsiElement element) throws IncorrectOperationException {
        // Invalidate cache when binding to a new element
        keywordCache.remove(getElement().getPresentableText().trim().toLowerCase());
        return super.bindToElement(element);
    }

    public static void invalidateCache(Project project) {
        // Invalidate the entire cache if needed (e.g., on manual refresh)
        keywordCache.clear();
    }


    @NotNull
    @Override
    public Object[] getVariants() {
        return EMPTY_ARRAY;
    }
}
