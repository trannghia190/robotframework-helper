package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.psi.RobotFeatureFileType;
import com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData;
import com.github.nghiatm.robotframeworkplugin.psi.RobotResourceFileType;
import com.github.nghiatm.robotframeworkplugin.psi.dto.ImportType;
import com.github.nghiatm.robotframeworkplugin.psi.dto.VariableStatementDto;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.DefinedKeyword;
import com.github.nghiatm.robotframeworkplugin.psi.element.DefinedVariable;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinition;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordFile;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordStatement;
import com.github.nghiatm.robotframeworkplugin.psi.element.RobotFile;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinition;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinitionId;
import com.github.nghiatm.robotframeworkplugin.psi.util.PatternUtil;
import com.github.nghiatm.robotframeworkplugin.psi.util.VariableStatementUtil;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValue;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.psi.util.PsiTreeUtil;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData.ResolutionCacheValue;

/**
 * @author
 * @since 2014-06-16
 */
public class ResolverUtils {

    private static final int MAX_KEYWORD_WALK_DEPTH = 100;
    private static final Pattern VARIABLE_BASENAME = Pattern.compile("([\\$\\@\\%\\&]\\{[a-zA-Z0-9 _]+)[^a-zA-Z0-9 _}].*");
    private static final Pattern IF_ELSE_PATTERN = Pattern.compile("IF|ELSE( IF)?");
    private static final Pattern VARIABLE_IS_NUMBER = Pattern.compile("\\$\\{[-+]?[0-9.]+\\b.*");
    private static final Pattern TRY_EXCEPT_PATTERN = Pattern.compile("TRY|EXCEPT|FINALLY");
    private static final String EXTERNAL_KEYWORD_CACHE_PREFIX = "external-keyword:";
    private static final String EXTERNAL_FOLDER_PREFIX = "external-folder:";
    private static final Key<CachedValue<List<DefinedVariable>>> PROJECT_GLOBAL_VARIABLES =
            Key.create("robot.project.global.variables");

    private ResolverUtils() {
    }

    @Nullable
    public static PsiElement resolveKeywordFromFile(@Nullable String keywordText, @Nullable PsiFile file) {
        String normalized = normalizeKeywordForResolution(keywordText);
        if (normalized == null || file == null || !(file instanceof RobotFile)) {
            return null;
        }

        RobotFile currentRobotFile = (RobotFile) file;
        List<PsiElement> matches = doResolveKeywordAll(currentRobotFile.getProject(), normalized, Collections.singleton(currentRobotFile), true);
        if (!matches.isEmpty()) {
            return matches.get(0);
        }

        RobotProjectData projectData = RobotProjectData.getInstance(file.getProject());
        String externalCacheKey = buildExternalKeywordCacheKey(file, normalized);
        ResolutionCacheValue cachedResult = projectData.getResolutionFromCache(externalCacheKey);
        if (cachedResult.isPresent()) {
            return cachedResult.getElement();
        }

        Set<RobotFile> robotFiles = new LinkedHashSet<>();
        for (String path : getConfiguredResolveFolders(RobotOptionsProvider.getInstance().getAdditionalResolveImport())) {
            robotFiles.addAll(getAllFilesInFolder(file.getProject(), path));
        }
        for (String pythonPath : getConfiguredResolveFolders(RobotOptionsProvider.getInstance().getPythonPath())) {
            robotFiles.addAll(getAllFilesInFolder(file.getProject(), pythonPath));
        }
        List<PsiElement> externalMatches = doResolveKeywordAll(file.getProject(), normalized, robotFiles, false);
        PsiElement externalResult = externalMatches.isEmpty() ? null : externalMatches.get(0);
        projectData.cacheResolution(externalCacheKey, externalResult);
        return externalResult;
    }

    /**
     * Resolves a keyword by name and returns EVERY match across the candidate files
     * (including imports and BuiltIn). Used by poly-variant references to feed
     * IntelliJ's standard "Multiple definitions found" chooser when the same keyword
     * name is defined in more than one library / file. Order is preserved: matches
     * declared directly in the file come first, then matches in imports (in
     * declaration order), then matches from external/folder resolution.
     */
    @NotNull
    public static List<PsiElement> resolveAllKeywordsFromFile(@Nullable String keywordText, @Nullable PsiFile file) {
        String normalized = normalizeKeywordForResolution(keywordText);
        if (normalized == null || file == null || !(file instanceof RobotFile)) {
            return Collections.emptyList();
        }

        RobotFile currentRobotFile = (RobotFile) file;
        List<PsiElement> results = new ArrayList<>();
        results.addAll(doResolveKeywordAll(currentRobotFile.getProject(), normalized, Collections.singleton(currentRobotFile), true));
        if (!results.isEmpty()) {
            // Keep the behavior of the single-result resolver: only the file's own
            // imports are considered when at least one is already declared here. The
            // external/folder pass is only a fallback for unresolved keywords.
            return results;
        }

        Set<RobotFile> robotFiles = new LinkedHashSet<>();
        for (String path : getConfiguredResolveFolders(RobotOptionsProvider.getInstance().getAdditionalResolveImport())) {
            robotFiles.addAll(getAllFilesInFolder(file.getProject(), path));
        }
        for (String pythonPath : getConfiguredResolveFolders(RobotOptionsProvider.getInstance().getPythonPath())) {
            robotFiles.addAll(getAllFilesInFolder(file.getProject(), pythonPath));
        }
        results.addAll(doResolveKeywordAll(file.getProject(), normalized, robotFiles, false));
        return results;
    }

    /**
     * Maps Robot Framework control-flow keywords (IF/ELSE, TRY/EXCEPT, RETURN, BREAK, ...)
     * to their underlying keyword before resolution. Returns {@code null} for inputs
     * that should not be resolved as keywords (e.g. lines containing '=').
     */
    @Nullable
    private static String normalizeKeywordForResolution(@Nullable String keywordText) {
        if (keywordText == null) {
            return null;
        }
        if (IF_ELSE_PATTERN.matcher(keywordText).matches()) {
            return "Run Keyword If";
        }
        if (TRY_EXCEPT_PATTERN.matcher(keywordText).matches()) {
            return "Run Keyword And Ignore Error";
        }
        if (keywordText.equals("CONTINUE")) {
            return "Continue For Loop";
        }
        if (keywordText.equals("BREAK")) {
            return "Exit For Loop";
        }
        if (keywordText.equals("RETURN")) {
            return "Return From Keyword";
        }
        if (keywordText.equals("VAR")) {
            return "Set Variable";
        }
        if (keywordText.contains("=")) {
            return null;
        }
        return keywordText;
    }

    /**
     * Collects every keyword whose visible name matches {@code keywordText} across the
     * given candidate files and (when {@code isIncludeBuiltin}) the implicit BuiltIn
     * library. The order matches declaration / import order so the resulting chooser
     * in IntelliJ shows candidates in the same order a user would read the source.
     */
    @NotNull
    private static List<PsiElement> doResolveKeywordAll(Project project, String keywordText, Set<RobotFile> robotFiles, boolean isIncludeBuiltin) {
        List<PsiElement> results = new ArrayList<>();
        Set<KeywordFile> importFiles = new HashSet<>();
        boolean includeTransitive = RobotOptionsProvider.getInstance().allowTransitiveImports();
        for (RobotFile robotFile : robotFiles) {
            ProgressManager.checkCanceled();
            collectMatchingKeywordReferences(robotFile.getDefinedKeywords(), keywordText, results);
            importFiles.addAll(robotFile.getImportedFiles(includeTransitive, isIncludeBuiltin));
        }
        for (KeywordFile imported : importFiles) {
            ProgressManager.checkCanceled();
            if (imported.getImportType() == ImportType.RESOURCE || imported.getImportType() == ImportType.LIBRARY) {
                collectMatchingKeywordReferences(imported.getDefinedKeywords(), keywordText, results);
            }
        }
        return results;
    }

    /**
     * Scans a collection of defined keywords for those matching {@code keywordText}
     * and appends their PSI references to {@code sink}, deduplicating by identity.
     * Uses the canonical name match (preserving the original behavior), the
     * Python-mapping fallback (so e.g. {@code foo_bar_baz} resolves from a Robot
     * call of {@code Foo Bar Baz}), AND a direct case-insensitive name-equality
     * fallback that bypasses the {@link PatternBuilder}-based regex. The last
     * fallback matters because the regex is built from a Python function name
     * (e.g. {@code get_current_date}) whose pattern only matches strings made
     * of the same letters in the same order — it can miss Robot keywords whose
     * text differs only by separators (extra spaces, tabs, underscores inside
     * the wrong spot) or by short Robot-side aliases. The original
     * single-result {@code KeywordFile.getDefinedKeyword(name)} path accepted
     * those aliases; this helper restores that permissiveness so the
     * "Multiple definitions found" chooser stays in sync with the original
     * single-target behavior.
     */
    private static void collectMatchingKeywordReferences(@NotNull Collection<DefinedKeyword> keywords, @NotNull String keywordText, @NotNull List<PsiElement> sink) {
        String mapped = PythonResolver.mapRobotKeywordToPythonFunction(keywordText);
        boolean mappingChanged = !mapped.equals(keywordText);
        String normalizedText = PatternUtil.functionToKeyword(keywordText).trim();
        for (DefinedKeyword keyword : keywords) {
            boolean matches = keyword.matches(keywordText)
                    || (mappingChanged && keyword.matches(mapped))
                    || matchesKeywordName(keyword, normalizedText)
                    || (mappingChanged && matchesKeywordName(keyword, mapped));
            if (!matches) {
                continue;
            }
            PsiElement reference = keyword.reference();
            if (reference == null || containsReference(sink, reference)) {
                continue;
            }
            sink.add(reference);
        }
    }

    /**
     * Returns true when {@code keyword}'s canonical name equals {@code candidate}
     * after normalizing both to lowercase and stripping the underscore-vs-space
     * distinction Robot Framework itself treats as equivalent. This is the
     * loose comparison that the original {@code KeywordFile.getDefinedKeyword}
     * implementations relied on implicitly via their fall-through to
     * {@code stream().filter(k -> k.matches(name))}.
     */
    private static boolean matchesKeywordName(@NotNull DefinedKeyword keyword, @NotNull String candidate) {
        if (candidate == null || candidate.isEmpty()) {
            return false;
        }
        String own = keyword.getKeywordName();
        if (own == null || own.isEmpty()) {
            return false;
        }
        return PatternUtil.functionToKeyword(own).trim().equalsIgnoreCase(PatternUtil.functionToKeyword(candidate).trim());
    }

    private static boolean containsReference(@NotNull List<PsiElement> sink, @NotNull PsiElement element) {
        for (PsiElement existing : sink) {
            if (existing.equals(element)) {
                return true;
            }
        }
        return false;
    }

    public static List<RobotFile> getAllFilesInFolder(Project project, String folderPath) {
        String normalizedPath = normalizeFolderPath(folderPath);
        if (normalizedPath == null) {
            return Collections.emptyList();
        }
        RobotProjectData projectData = RobotProjectData.getInstance(project);
        String folderKey = EXTERNAL_FOLDER_PREFIX + normalizedPath;
        if (projectData.hasExternalRobotFolderCache(folderKey)) {
            return projectData.getExternalRobotFiles(folderKey);
        }
        VirtualFile targetFolder = findFolder(normalizedPath);
        List<RobotFile> fileList = new ArrayList<>();
        if (targetFolder != null && targetFolder.isDirectory()) {
            getAllFiles(project, targetFolder, fileList);
        }
        projectData.cacheExternalRobotFiles(project, folderKey, fileList);
        return fileList;
    }

    @Nullable
    private static VirtualFile findFolder(@NotNull String normalizedPath) {
        try {
            return LocalFileSystem.getInstance().findFileByNioFile(Paths.get(normalizedPath));
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    @Nullable
    private static String normalizeFolderPath(@Nullable String folderPath) {
        if (StringUtils.isBlank(folderPath)) {
            return null;
        }
        String trimmed = folderPath.trim();
        while (trimmed.endsWith("/") || trimmed.endsWith("\\")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    @NotNull
    private static List<String> getConfiguredResolveFolders(@Nullable String value) {
        if (StringUtils.isBlank(value)) {
            return Collections.emptyList();
        }
        List<String> results = new ArrayList<>();
        for (String rawPath : value.split(";")) {
            String normalizedPath = normalizeFolderPath(rawPath);
            if (normalizedPath != null) {
                results.add(normalizedPath);
            }
        }
        return results;
    }

    @NotNull
    private static String buildExternalKeywordCacheKey(@NotNull PsiFile file, @NotNull String keywordText) {
        VirtualFile virtualFile = file.getOriginalFile().getVirtualFile();
        String filePath = virtualFile == null ? null : virtualFile.getPath();
        return RobotProjectData.getInstance(file.getProject())
                .buildScopedCacheKey(filePath, EXTERNAL_KEYWORD_CACHE_PREFIX + RobotKeywordReference.normalize(keywordText));
    }

    private static void getAllFiles(Project project, VirtualFile folder, List<RobotFile> fileList) {
        for (VirtualFile file : folder.getChildren()) {
            ProgressManager.checkCanceled();
            if (file.isDirectory()) {
                continue;
            }
            if (file.getFileType() instanceof RobotFeatureFileType) {
                RobotFile robotFile = (RobotFile) PsiManager.getInstance(project).findFile(file);
                if (robotFile != null) {
                    fileList.add(robotFile);
                }
            }
        }
    }

    @Nullable
    public static PsiElement resolveVariableFromFile(@Nullable String variableText, @Nullable PsiFile file) {
        List<PsiElement> all = resolveAllVariablesFromFile(variableText, file);
        return all.isEmpty() ? null : all.get(0);
    }

    /**
     * Multi-result variant of {@link #resolveVariableFromFile}. Returns every
     * defined variable in the file whose name matches {@code variableText},
     * preserving the order in which the definitions appear in the source. Used by
     * poly-variant references so the IDE can show a chooser when a {@code ${VAR}}
     * reference could point to several definitions (e.g. the same name set in
     * Variables and Test Setup, or duplicated in imported resources).
     */
    @NotNull
    public static List<PsiElement> resolveAllVariablesFromFile(@Nullable String variableText, @Nullable PsiFile file) {
        return resolveAllVariablesFromFile(variableText, file, null);
    }

    /**
     * Multi-result variant that additionally honors the scope of {@code VAR} statements: a
     * {@code TEST} scoped variable only matches when {@code position} is inside the defining test
     * case (or a user keyword, which may be invoked from it).
     */
    @NotNull
    public static List<PsiElement> resolveAllVariablesFromFile(@Nullable String variableText, @Nullable PsiFile file,
                                                               @Nullable PsiElement position) {
        if (variableText == null || file == null || !(file instanceof RobotFile)) {
            return Collections.emptyList();
        }
        RobotFile robotFile = (RobotFile) file;
        Collection<DefinedVariable> definedVariables = robotFile.getDefinedVariables();
        List<PsiElement> results = new ArrayList<>();
        for (DefinedVariable variable : definedVariables) {
            if (matchesVariable(variable, variableText, position)) {
                addReference(results, variable);
            }
        }
        Matcher m = VARIABLE_BASENAME.matcher(variableText);
        if (m.matches()) {
            String baseName = m.group(1) + "}";
            for (DefinedVariable variable : definedVariables) {
                if (matchesVariable(variable, baseName, position)) {
                    addReference(results, variable);
                }
            }
        }
        return results;
    }

    /**
     * Resolves {@code ${VAR}} references to {@code VAR ... scope=GLOBAL} statements declared in any
     * file of the project (GLOBAL scope is project wide).
     */
    @NotNull
    public static List<PsiElement> resolveAllGlobalVariablesFromProject(@Nullable String variableText,
                                                                        @Nullable Project project) {
        if (variableText == null || project == null) {
            return Collections.emptyList();
        }
        List<PsiElement> results = new ArrayList<>();
        for (DefinedVariable variable : getProjectGlobalVariables(project)) {
            if (variable.matches(variableText)) {
                addReference(results, variable);
            }
        }
        return results;
    }

    private static void addReference(@NotNull List<PsiElement> results, @NotNull DefinedVariable variable) {
        PsiElement ref = variable.reference();
        if (ref != null && !results.contains(ref)) {
            results.add(ref);
        }
    }

    private static boolean matchesVariable(@NotNull DefinedVariable variable, @NotNull String text,
                                           @Nullable PsiElement position) {
        if (!variable.matches(text)) {
            return false;
        }
        // built-in / imported variables keep the legacy behaviour; only VAR statements are scope-aware
        return !(variable instanceof VariableStatementDto) || variable.isInScope(position);
    }

    /**
     * Every {@code VAR ... scope=GLOBAL} statement in the project. Cached per project and computed
     * lazily; skipped in dumb mode because it walks the PSI of every robot file.
     */
    @NotNull
    public static List<DefinedVariable> getProjectGlobalVariables(@NotNull Project project) {
        if (DumbService.isDumb(project)) {
            return Collections.emptyList();
        }
        CachedValue<List<DefinedVariable>> cached = project.getUserData(PROJECT_GLOBAL_VARIABLES);
        if (cached == null) {
            cached = CachedValuesManager.getManager(project).createCachedValue(
                    new CachedValueProvider<List<DefinedVariable>>() {
                        @Override
                        public CachedValueProvider.Result<List<DefinedVariable>> compute() {
                            return CachedValueProvider.Result.create(collectProjectGlobalVariables(project),
                                    PsiModificationTracker.MODIFICATION_COUNT);
                        }
                    }, false);
            project.putUserData(PROJECT_GLOBAL_VARIABLES, cached);
        }
        return cached.getValue();
    }

    @NotNull
    private static List<DefinedVariable> collectProjectGlobalVariables(@NotNull Project project) {
        List<DefinedVariable> results = new ArrayList<>();
        PsiManager manager = PsiManager.getInstance(project);
        GlobalSearchScope scope = GlobalSearchScope.projectScope(project);
        for (FileType type : Arrays.<FileType>asList(RobotFeatureFileType.getInstance(), RobotResourceFileType.getInstance())) {
            for (VirtualFile virtualFile : FileTypeIndex.getFiles(type, scope)) {
                PsiFile psiFile = manager.findFile(virtualFile);
                if (psiFile instanceof RobotFile) {
                    for (VariableDefinition definition : PsiTreeUtil.findChildrenOfType(psiFile, VariableDefinition.class)) {
                        if (!VariableStatementUtil.GLOBAL.equals(VariableStatementUtil.getNonLocalScope(definition))) {
                            continue;
                        }
                        VariableDefinitionId identifier = VariableStatementUtil.getIdentifier(definition);
                        if (identifier != null) {
                            results.add(new VariableStatementDto(identifier, identifier.getText(),
                                    VariableStatementUtil.GLOBAL, null));
                        }
                    }
                }
            }
        }
        return results;
    }

    @Nullable
    public static PsiElement resolveVariableFromStatement(@Nullable String variableText, @Nullable PsiElement parent,
                                                          boolean allowGlobalVariables) {
        List<PsiElement> all = resolveAllVariablesFromStatement(variableText, parent, allowGlobalVariables);
        return all.isEmpty() ? null : all.get(0);
    }

    /**
     * Multi-result variant of {@link #resolveVariableFromStatement}. Returns every
     * variable declaration reachable through the same scoping logic (defined-after
     * the reference site inside the enclosing keyword, recursively walked keyword
     * bodies, declared variables on the keyword, and the special numeric-literal
     * case). The result list preserves source order so the IDE's chooser shows
     * candidates in the order a user would read them.
     */
    @NotNull
    public static List<PsiElement> resolveAllVariablesFromStatement(@Nullable String variableText, @Nullable PsiElement parent,
                                                                    boolean allowGlobalVariables) {
        if (variableText == null || parent == null) {
            return Collections.emptyList();
        }
        if (parent instanceof Argument || parent instanceof KeywordInvokable) {
            parent = parent.getParent();
        }
        PsiElement containingStatement = parent.getParent();
        if (containingStatement instanceof VariableDefinition) {
            parent = containingStatement;
            containingStatement = containingStatement.getParent();
        }
        List<PsiElement> results = new ArrayList<>();
        if (containingStatement instanceof KeywordDefinition) {
            PsiElement[] children = containingStatement.getChildren();
            boolean seenParent = false;
            for (int i = children.length - 1; i >= 0; i--) {
                PsiElement child = children[i];
                if (child == parent) {
                    seenParent = true;
                    continue;
                }
                if (!seenParent) {
                    continue;
                }
                if (child instanceof DefinedVariable) {
                    if (((DefinedVariable) child).matches(variableText)) {
                        results.add(child);
                    }
                } else if (child instanceof KeywordStatement && allowGlobalVariables) {
                    PsiElement reference = walkKeyword((KeywordStatement) child, variableText);
                    if (reference != null) {
                        results.add(reference);
                    }
                }
            }
            for (DefinedVariable variable : ((KeywordDefinition) containingStatement).getDeclaredVariables()) {
                if (variable.matches(variableText)) {
                    PsiElement ref = variable.reference();
                    if (ref != null) {
                        results.add(ref);
                    }
                }
            }
        }
        if (VARIABLE_IS_NUMBER.matcher(variableText).matches()) {
            results.add(parent);
        }
        return results;
    }

    @Nullable
    private static PsiElement walkKeyword(@Nullable KeywordStatement statement, String text) {
        return walkKeyword(statement, text, new HashSet<>(), new HashMap<>(), 0);
    }

    @Nullable
    private static PsiElement walkKeyword(@Nullable KeywordStatement statement, String text,
                                          Set<PsiElement> visitedKeywords,
                                          Map<PsiElement, PsiElement> memo, int depth) {
        if (statement == null || depth > MAX_KEYWORD_WALK_DEPTH) {
            return null;
        }
        ProgressManager.checkCanceled();
        if (memo.containsKey(statement)) {
            return memo.get(statement);
        }

        DefinedVariable variable = statement.getGlobalVariable();
        if (variable != null && variable.matches(text)) {
            PsiElement res = variable.reference();
            memo.put(statement, res);
            return res;
        }

        KeywordInvokable invokable = statement.getInvokable();
        if (invokable == null) {
            memo.put(statement, null);
            return null;
        }
        PsiReference reference = invokable.getReference();
        if (reference == null) {
            memo.put(statement, null);
            return null;
        }
        PsiElement resolved = reference.resolve();
        if (resolved == null && reference instanceof PsiPolyVariantReference) {
            // When the reference is poly-variant, take the first candidate so the
            // recursive walk can continue into the chosen keyword's body. The user
            // still gets the full chooser when they actually navigate.
            ResolveResult[] results = ((PsiPolyVariantReference) reference).multiResolve(false);
            if (results.length > 0) {
                resolved = results[0].getElement();
            }
        }
        if (!(resolved instanceof KeywordDefinition) || !visitedKeywords.add(resolved)) {
            memo.put(statement, null);
            return null;
        }

        List<KeywordInvokable> keywords = ((KeywordDefinition) resolved).getInvokedKeywords();
        for (int i = keywords.size() - 1; i >= 0; i--) {
            PsiElement parent = keywords.get(i).getParent();
            if (parent instanceof KeywordStatement) {
                PsiElement result = walkKeyword((KeywordStatement) parent, text, visitedKeywords, memo, depth + 1);
                if (result != null) {
                    memo.put(statement, result);
                    return result;
                }
            }
        }
        memo.put(statement, null);
        return null;
    }
}
