package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.Import;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordStatement;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceCollector;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceEntity;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiPolyVariantReferenceBase;
import com.intellij.psi.ResolveResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData.ResolutionCacheValue;

/**
 * @author Scott Albertine
 */
public class RobotArgumentReference extends PsiPolyVariantReferenceBase<Argument> {
    private static final String ARGUMENT_CACHE_PREFIX = "argument:";

    public RobotArgumentReference(@NotNull Argument element) {
        super(element, false);
    }

    /**
     * Returns every match for this argument's text. When the same import name or
     * keyword call resolves to more than one Python class / Robot file
     * (e.g. user-defined library shadowing a BuiltIn, or two venvs exposing the
     * same package), IntelliJ's standard "Multiple definitions found" chooser is
     * shown automatically. The single-resolution path is preserved when there is
     * exactly one candidate.
     */
    @NotNull
    @Override
    public ResolveResult[] multiResolve(boolean incompleteCode) {
        Argument arg = arg();
        PsiElement parent = arg.getParent();
        String presentableText = normalizeText(arg);
        PerformanceCollector debug = new PerformanceCollector((PerformanceEntity) arg, "multiResolve");

        try {
            List<PsiElement> results = new ArrayList<>();
            if (parent instanceof Import) {
                PsiElement secondChild = getSecondChild(parent);
                if (secondChild == arg) {
                    Import importElement = (Import) parent;
                    if (importElement.isResource()) {
                        PsiElement single = resolveResource(presentableText);
                        if (single != null) {
                            results.add(single);
                        }
                    } else if (importElement.isLibrary() || importElement.isVariables()) {
                        results.addAll(resolveLibraryAll(presentableText));
                    }
                }
            } else if (parent instanceof KeywordStatement) {
                results.addAll(ResolverUtils.resolveAllKeywordsFromFile(presentableText, arg.getContainingFile()));
            }
            if (results.isEmpty()) {
                return ResolveResult.EMPTY_ARRAY;
            }
            // Diagnostic: log what multiResolve is producing so the user can see
            // exactly which candidates reach the chooser. Particularly useful
            // when `Library X` jumps to a single target instead of opening the
            // chooser as expected.
            com.github.nghiatm.robotframeworkplugin.psi.util.LogUtil.debug(
                    "RobotArgumentReference.multiResolve '" + presentableText + "' -> " + results.size() + " result(s)",
                    "RobotArgumentReference", "multiResolve", arg.getProject());
            return PsiElementResolveResult.createResults(results);
        } catch (Exception e) {
            return ResolveResult.EMPTY_ARRAY;
        } finally {
            debug.complete();
        }
    }

    /**
     * Single-resolution entry point. Returns the candidate only if it is unique,
     * otherwise {@code null} so the IDE falls back to {@link #multiResolve} and
     * shows the standard chooser. Kept for non-navigation callers (find usages,
     * variable highlighting) that only care about one result.
     */
    @Nullable
    @Override
    public PsiElement resolve() {
        Argument arg = arg();
        String presentableText = normalizeText(arg);
        PerformanceCollector debug = new PerformanceCollector((PerformanceEntity) arg, "resolve");
        try {
            RobotProjectData projectData = RobotProjectData.getInstance(arg.getProject());
            String cacheKey = buildCacheKey(presentableText);
            ResolutionCacheValue cachedResult = projectData.getResolutionFromCache(cacheKey);
            if (cachedResult.isPresent()) {
                return cachedResult.getElement();
            }

            PsiElement parent = arg.getParent();
            PsiElement result = null;
            if (parent instanceof Import) {
                PsiElement secondChild = getSecondChild(parent);
                if (secondChild == arg) {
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
            // Only cache successful resolutions. Caching `null` would poison the
            // negative-resolution cache (see RobotProjectData.cacheResolution), making
            // the reference permanently unresolvable until the user manually
            // invalidates caches — even after the underlying issue is fixed.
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

    private Argument arg() {
        return getElement();
    }

    @NotNull
    private String normalizeText(@NotNull Argument arg) {
        String text = arg.getPresentableText();
        if (text.contains("${CURDIR}")) {
            VirtualFile vf = arg.getContainingFile().getVirtualFile();
            if (vf != null && vf.getParent() != null) {
                text = text.replace("${CURDIR}", vf.getParent().getPath());
            }
        }
        return text;
    }

    private static PsiElement getSecondChild(PsiElement element) {
        if (element == null) {
            return null;
        }
        PsiElement[] children = element.getChildren();
        return children.length > 0 ? children[0] : null;
    }

    private PsiElement resolveKeyword(String presentableText) {
        return ResolverUtils.resolveKeywordFromFile(presentableText, arg().getContainingFile());
    }

    @Nullable
    private PsiElement resolveLibrary(String presentableText) {
        List<PsiElement> all = resolveLibraryAll(presentableText);
        return all.isEmpty() ? null : all.get(0);
    }

    /**
     * Library import resolution that returns every candidate. Used by
     * {@link #multiResolve} so the IDE can present the chooser when more than one
     * Python module / .yaml variable file / .robot resource matches the import
     * name (which happens whenever the project has multiple SDKs / venvs attached).
     */
    @NotNull
    private List<PsiElement> resolveLibraryAll(@NotNull String presentableText) {
        if (presentableText.endsWith(".yaml")) {
            PsiElement single = RobotFileManager.findOtherFiles(arg().getPresentableText(),
                    arg().getProject(), arg());
            return single == null ? Collections.emptyList() : Collections.singletonList(single);
        }
        if (presentableText.endsWith(".robot")) {
            PsiElement single = resolveResource(presentableText);
            return single == null ? Collections.emptyList() : Collections.singletonList(single);
        }
        // Python library: a single name can map to multiple Python classes across
        // the attached SDKs. The single-resolution resolver caches the first hit
        // and returns it; here we surface all hits so the user can pick.
        List<PsiElement> primary = RobotFileManager.findPythonAll(presentableText,
                arg().getProject(), arg());
        if (!primary.isEmpty()) {
            return primary;
        }
        // Fallback to the legacy single-result API in case the multi-result variant
        // is unavailable on older IntelliJ platforms.
        PsiElement legacy = RobotFileManager.findPython(presentableText, arg().getProject(), arg());
        return legacy == null ? Collections.emptyList() : Collections.singletonList(legacy);
    }

    private PsiElement resolveResource(String presentableText) {
        return RobotFileManager.findRobot(presentableText,
                arg().getProject(), arg());
    }

    private String buildCacheKey(String presentableText) {
        VirtualFile virtualFile = arg().getContainingFile().getOriginalFile().getVirtualFile();
        String filePath = virtualFile == null ? null : virtualFile.getPath();
        return RobotProjectData.getInstance(arg().getProject())
                .buildScopedCacheKey(filePath, ARGUMENT_CACHE_PREFIX + RobotKeywordReference.normalize(presentableText));
    }

    @NotNull
    @Override
    public Object[] getVariants() {
        return EMPTY_ARRAY;
    }
}
