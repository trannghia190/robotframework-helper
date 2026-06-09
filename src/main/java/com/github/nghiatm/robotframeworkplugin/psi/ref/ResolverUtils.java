package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.psi.RobotFeatureFileType;
import com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData;
import com.github.nghiatm.robotframeworkplugin.psi.dto.ImportType;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.DefinedKeyword;
import com.github.nghiatm.robotframeworkplugin.psi.element.DefinedVariable;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinition;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordFile;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordStatement;
import com.github.nghiatm.robotframeworkplugin.psi.element.RobotFile;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinition;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiReference;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    private ResolverUtils() {
    }

    @Nullable
    public static PsiElement resolveKeywordFromFile(@Nullable String keywordText, @Nullable PsiFile file) {
        if (keywordText == null || file == null || !(file instanceof RobotFile)) {
            return null;
        } else if (IF_ELSE_PATTERN.matcher(keywordText).matches()) {
            keywordText = "Run Keyword If";
        } else if (TRY_EXCEPT_PATTERN.matcher(keywordText).matches()) {
            keywordText = "Run Keyword And Ignore Error";
        } else if (keywordText.equals("CONTINUE")) {
            keywordText = "Continue For Loop";
        } else if (keywordText.equals("BREAK")) {
            keywordText = "Exit For Loop";
        } else if (keywordText.equals("RETURN")) {
            keywordText = "Return From Keyword";
        } else if (keywordText.equals("VAR")) {
            keywordText = "Set Variable";
        }
        if (keywordText.contains("=")) {
            return null;
        }

        RobotFile currentRobotFile = (RobotFile) file;
        PsiElement result = doResolveKeyword(currentRobotFile.getProject(), keywordText, Collections.singleton(currentRobotFile), true);
        if (result != null) {
            return result;
        }

        RobotProjectData projectData = RobotProjectData.getInstance(file.getProject());
        String externalCacheKey = buildExternalKeywordCacheKey(file, keywordText);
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
        result = doResolveKeyword(file.getProject(), keywordText, robotFiles, false);
        projectData.cacheResolution(externalCacheKey, result);
        return result;
    }

    private static PsiElement doResolveKeyword(Project project, String keywordText, Set<RobotFile> robotFiles, boolean isIncludeBuiltin) {
        Set<KeywordFile> importFiles = new HashSet<>();
        boolean includeTransitive = RobotOptionsProvider.getInstance().allowTransitiveImports();
        for (RobotFile robotFile : robotFiles) {
            ProgressManager.checkCanceled();
            Optional<DefinedKeyword> match = robotFile.getDefinedKeyword(keywordText);
            if (match.isPresent()) {
                return match.get().reference();
            }

            importFiles.addAll(robotFile.getImportedFiles(includeTransitive, isIncludeBuiltin));
        }
        for (KeywordFile imported : importFiles) {
            ProgressManager.checkCanceled();
            if (imported.getImportType() == ImportType.RESOURCE || imported.getImportType() == ImportType.LIBRARY) {
                Optional<DefinedKeyword> match = imported.getDefinedKeyword(keywordText);
                if (match.isPresent()) {
                    return match.get().reference();
                }
            }
        }
        return null;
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
        if (variableText == null || file == null || !(file instanceof RobotFile)) {
            return null;
        }
        RobotFile robotFile = (RobotFile) file;
        Collection<DefinedVariable> definedVariables = robotFile.getDefinedVariables();
        for (DefinedVariable variable : definedVariables) {
            if (variable.matches(variableText)) {
                return variable.reference();
            }
        }
        Matcher m = VARIABLE_BASENAME.matcher(variableText);
        if (m.matches()) {
            String baseName = m.group(1) + "}";
            for (DefinedVariable variable : definedVariables) {
                if (variable.matches(baseName)) {
                    return variable.reference();
                }
            }
        }

        return null;
    }

    @Nullable
    public static PsiElement resolveVariableFromStatement(@Nullable String variableText, @Nullable PsiElement parent,
                                                          boolean allowGlobalVariables) {
        if (variableText == null || parent == null) {
            return null;
        }
        if (parent instanceof Argument || parent instanceof KeywordInvokable) {
            parent = parent.getParent();
        }
        PsiElement containingStatement = parent.getParent();
        if (containingStatement instanceof VariableDefinition) {
            parent = containingStatement;
            containingStatement = containingStatement.getParent();
        }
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
                        return child;
                    }
                } else if (child instanceof KeywordStatement) {
                    PsiElement reference = allowGlobalVariables ? walkKeyword((KeywordStatement) child, variableText) : null;
                    if (reference != null) {
                        return reference;
                    }
                }
            }
            for (DefinedVariable variable : ((KeywordDefinition) containingStatement).getDeclaredVariables()) {
                if (variable.matches(variableText)) {
                    return variable.reference();
                }
            }
        }
        if (VARIABLE_IS_NUMBER.matcher(variableText).matches()) {
            return parent;
        }
        return null;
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
