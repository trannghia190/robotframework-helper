package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData;
import com.github.nghiatm.robotframeworkplugin.psi.util.LogUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.ProjectScope;
import com.jetbrains.python.psi.PyFile;
import com.jetbrains.python.psi.stubs.PyModuleNameIndex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData.ResolutionCacheValue;

/**
 * This handles finding Robot files or python classes/files.
 *
 * @author mrubino
 * @since 2014-06-28
 */
public class RobotFileManager {
    private static final String FILE_LOOKUP_PREFIX = "file:";

    private RobotFileManager() {
    }

    @Nullable
    private static synchronized PsiElement getFromCache(@NotNull String value, @NotNull Project project) {
        return RobotProjectData.getInstance(project).getFromCache(value);
    }

    private static synchronized void addToCache(@Nullable PsiElement element, @NotNull String value) {
        if (element != null && !element.getProject().isDisposed()) {
            RobotProjectData.getInstance(element.getProject()).addToCache(element, value);
        }
    }

    @Nullable
    public static PsiElement findRobot(@Nullable String resource, @NotNull Project project,
                                       @NotNull PsiElement originalElement) {
        LogUtil.debug("Start findRobot: " + resource, "RobotFileManager", "findRobot", project);
        if (resource == null) {
            return null;
        }
        resource = replacePredefinedVariables(resource, project);
        String[] file = getFilename(resource, "");
        String path = normalizeSearchPath(file[0], originalElement, resource, project);

        PsiElement result = getFromCache(path + file[1], project);
        if (result != null) {
            LogUtil.debug("Found [" + resource + "] in cache: " + result.getContainingFile().getOriginalFile().getVirtualFile().getCanonicalPath(), "RobotFileManager", "findRobot", project);
            return result;
        }

        debug(resource, "Attempting project search (keywords)", project);
        result = findProjectFile(resource, path, file[1], project, originalElement);
        if (result == null) {
            debug(resource, "Attempting global search (keywords)", project);
            result = findGlobalFile(resource, path, file[1], project, originalElement);
        }
        if (result == null) {
            result = findWithPythonPath(resource, project, originalElement, file);
        }

        if (result != null) {
            LogUtil.debug("Found: " + result, "RobotFileManager", "findRobot", project);
            addToCache(result, result.getContainingFile().getOriginalFile().getVirtualFile().getCanonicalPath());
        }
        return result;
    }

    @Nullable
    private static PsiElement findWithPythonPath(@NotNull String resource, @NotNull Project project,
                                                 @NotNull PsiElement originalElement, String[] file) {
        if (file[0].startsWith("/") || file[0].contains(":/")) {
            return null;
        }
        for (String pythonPath : RobotOptionsProvider.getInstance().getPythonPath().split(";")) {
            if (pythonPath == null || pythonPath.isBlank()) {
                continue;
            }
            String pythonSourcePath = pythonPath;
            if (!file[0].trim().isEmpty()) {
                String addPath = file[0].replace(".", "");
                if (!pythonPath.endsWith("/") && !addPath.startsWith("/")) {
                    pythonSourcePath = pythonSourcePath.concat("/");
                }
                pythonSourcePath = pythonSourcePath.concat(addPath);
            }
            if (!pythonSourcePath.endsWith("/")) {
                pythonSourcePath = pythonSourcePath.concat("/");
            }
            PsiElement result = findGlobalFile(resource, pythonSourcePath, file[1], project, originalElement);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    private static String replacePredefinedVariables(String target, Project project) {
        for (Map.Entry<String, String> entry : RobotOptionsProvider.getInstance(project).getReplacementVariables().entrySet()) {
            target = target.replaceAll("([$@%&]\\{" + entry.getKey() + "+)}", entry.getValue());
        }
        return target;
    }

    @Nullable
    public static PsiElement findOtherFiles(@Nullable String library, @NotNull Project project,
                                            @NotNull PsiElement originalElement) {
        LogUtil.debug("Start findOtherFiles: " + library, "RobotFileManager", "findOtherFiles", project);
        if (library == null) {
            return null;
        }
        library = replacePredefinedVariables(library, project);

        PsiElement result = getFromCache(library, project);
        if (result != null) {
            LogUtil.debug("Found from cached: " + result, "RobotFileManager", "findPython", project);
            return result;
        }

        String[] file = getFilename(library, "");
        debug(library, "Attempting project search (python)", project);
        result = findProjectFile(library, file[0], file[1], project, originalElement);
        if (result == null) {
            debug(library, "Attempting global search (python)", project);
            result = findGlobalFile(library, file[0], file[1], project, originalElement);
        }
        if (result == null) {
            result = findWithPythonPath(library, project, originalElement, file);
        }

        if (result != null) {
            addToCache(result, library);
        }
        return result;
    }

    @Nullable
    public static PsiElement findPython(@Nullable String library, @NotNull Project project,
                                        @NotNull PsiElement originalElement) {
        LogUtil.debug("Start findPython: " + library, "RobotFileManager", "findPython", project);
        if (library == null) {
            return null;
        }
        library = replacePredefinedVariables(library, project);
        PsiElement result = getFromCache(library, project);
        if (result != null) {
            LogUtil.debug("Found from cached: " + result, "RobotFileManager", "findPython", project);
            return result;
        }

        debug(library, "Attempting class search (python)", project);
        result = PythonResolver.findClass(library, project);
        if (result != null) {
            addToCache(result, library);
            return result;
        }

        debug(library, "Attempting module search", project);
        List<PyFile> results = PyModuleNameIndex.find(library, project, true);
        if (!results.isEmpty()) {
            result = results.get(0);
            addToCache(result, library);
            return result;
        }

        String mod = library.replaceAll("\\.py$", "");
        if (!mod.contains("/")) {
            mod = mod.replaceAll("\\.", "\\/");
        }
        while (mod.contains("//")) {
            mod = mod.replace("//", "/");
        }
        if (mod.endsWith("/")) {
            mod += "__init__.py";
        }

        String[] file = getFilename(mod, ".py");
        debug(library, "Attempting project search (python)", project);
        result = findProjectFile(library, file[0], file[1], project, originalElement);
        if (result == null) {
            debug(library, "Attempting global search (python)", project);
            result = findGlobalFile(library, file[0], file[1], project, originalElement);
        }
        if (result == null) {
            result = findWithPythonPath(library, project, originalElement, file);
        }

        if (result != null) {
            addToCache(result, library);
        }
        return result;
    }

    @Nullable
    private static PsiFile findProjectFile(@NotNull String original, @NotNull String path, @NotNull String fileName,
                                           @NotNull Project project, @NotNull PsiElement originalElement) {
        return findFile(original, path, fileName, project, ProjectScope.getContentScope(project), originalElement, "project");
    }

    @Nullable
    private static PsiFile findGlobalFile(@NotNull String original, @NotNull String path, @NotNull String fileName,
                                          @NotNull Project project, @NotNull PsiElement originalElement) {
        return findFile(original, path, fileName, project, GlobalSearchScope.allScope(project), originalElement, "global");
    }

    @Nullable
    private static PsiFile findFile(@NotNull String original, @NotNull String path, @NotNull String fileName,
                                    @NotNull Project project, @NotNull GlobalSearchScope search,
                                    @NotNull PsiElement originalElement, @NotNull String scopeKind) {
        debug(original, "path::" + path, project);
        debug(original, "file::" + fileName, project);

        String normalizedPath = normalizeSearchPath(path, originalElement, original, project);
        String targetPath = normalizedPath + fileName;
        String cacheKey = buildLookupCacheKey(project, scopeKind, targetPath);
        RobotProjectData projectData = RobotProjectData.getInstance(project);
        ResolutionCacheValue cachedResult = projectData.getResolutionFromCache(cacheKey);
        if (cachedResult.isPresent()) {
            PsiElement cachedElement = cachedResult.getElement();
            return cachedElement instanceof PsiFile ? (PsiFile) cachedElement : null;
        }

        for (PsiFile candidate : FilenameIndex.getFilesByName(project, fileName, search)) {
            String canonicalPath = candidate.getOriginalFile().getVirtualFile().getCanonicalPath();
            if (targetPath.equals(canonicalPath)) {
                debug(original, "matched: " + canonicalPath, project);
                projectData.cacheResolution(cacheKey, candidate);
                return candidate;
            }
        }

        debug(original, "no acceptable matches", project);
        projectData.cacheResolution(cacheKey, null);
        return null;
    }

    @NotNull
    private static String normalizeSearchPath(@NotNull String path, @NotNull PsiElement originalElement,
                                              @NotNull String original, @NotNull Project project) {
        String result = path;
        if (!result.startsWith("/") && !result.startsWith(".") && !result.contains(":/")) {
            result = "./" + result;
        }
        if (result.contains("./")) {
            VirtualFile workingDir = originalElement.getContainingFile().getOriginalFile().getVirtualFile().getParent();
            if (workingDir == null) {
                workingDir = originalElement.getContainingFile().getVirtualFile().getParent();
            }
            if (workingDir != null) {
                VirtualFile relativePath = workingDir.findFileByRelativePath(result);
                if (relativePath != null && relativePath.isDirectory() && relativePath.getCanonicalPath() != null) {
                    debug(original, "changing relative path to: " + relativePath.getCanonicalPath(), project);
                    result = relativePath.getCanonicalPath();
                }
            }
        }
        if (!result.isEmpty() && !result.endsWith("/")) {
            result += "/";
        }
        return result.replace("${/}", "/");
    }

    @NotNull
    private static String buildLookupCacheKey(@NotNull Project project, @NotNull String scopeKind, @NotNull String targetPath) {
        return projectData(project).buildScopedCacheKey(null,
                FILE_LOOKUP_PREFIX + scopeKind + ":" + targetPath.toLowerCase(Locale.ROOT));
    }

    @NotNull
    private static RobotProjectData projectData(@NotNull Project project) {
        return RobotProjectData.getInstance(project);
    }

    @NotNull
    private static String[] getFilename(@NotNull String path, @NotNull String suffix) {
        String[] pathElements = path.split("(\\$\\{)?/(\\})?");
        String result;
        if (pathElements.length == 0) {
            result = path;
        } else {
            result = pathElements[pathElements.length - 1];
        }
        String[] results = new String[2];
        results[0] = path.replace(result, "").replace("${/}", "/");
        if (!result.toLowerCase(Locale.ROOT).endsWith(suffix.toLowerCase(Locale.ROOT))) {
            result += suffix;
        }
        results[1] = result;
        return results;
    }

    private static void debug(@NotNull String lookup, String data, @NotNull Project project) {
        if (RobotOptionsProvider.getInstance(project).isDebug()) {
            String message = String.format("[%s] %s", lookup, data);
            LogUtil.debug(message, "RobotFileManager", "Debug", project);
        }
    }
}
