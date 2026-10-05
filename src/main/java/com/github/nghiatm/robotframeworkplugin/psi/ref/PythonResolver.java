package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.jetbrains.python.psi.PyClass;
import com.jetbrains.python.psi.PyFile;
import com.jetbrains.python.psi.PyTargetExpression;
import com.jetbrains.python.psi.stubs.PyClassNameIndex;
import com.jetbrains.python.psi.stubs.PyVariableNameIndex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * @author mrubino
 */
public class PythonResolver {

//    private static final String PYTHON_PLUGIN_U = "Pythonid";
//    private static final String PYTHON_PLUGIN_CE = "PythonCore";
//    private static Boolean hasPython;

    private PythonResolver() {
    }

    @Nullable
    public static PyClass castClass(@Nullable PsiElement element) {
        try{
            if (element != null
//                && hasPython(element.getProject())
            ) {
                if (element instanceof PyClass) {
                    return (PyClass) element;
                }
            }
        }catch (Exception e){
            e.printStackTrace();
            return null;
        }

        return null;
    }

    @Nullable
    public static PyFile castFile(@Nullable PsiElement element) {
        try{
            if (element != null
//                && hasPython(element.getProject())
            ) {
                if (element instanceof PyFile) {
                    return (PyFile) element;
                }
            }
        }catch (Exception e){
            e.printStackTrace();
            return null;
        }

        return null;
    }

    @Nullable
    public static PyTargetExpression findVariable(@NotNull String name, @NotNull Project project) {
//        if (!hasPython(project)) {
//            return null;
//        }
        Collection<PyTargetExpression> variables = safeFindVariable(name, project);
        for (PyTargetExpression variable : variables) {
            String qName = variable.getQualifiedName();
            if (qName != null && qName.equals(name)) {
                return variable;
            }
            String vName = variable.getName();
            if (vName != null && vName.equals(name)) {
                return variable;
            }
        }
        return null;
    }

    @Nullable
    public static PyClass findClass(@NotNull String name, @NotNull Project project) {
//        if (!hasPython(project)) {
//            return null;
//        }
        String shortName = getShortName(name);

        // Priority 1: ask the index directly for the exact fully-qualified name. This is
        // unambiguous and survives multi-venv / multi-SDK indexing that was enabled by
        // default in PyCharm 2025.3+ (where PyClassNameIndex.find(shortName) can return
        // many classes with the same short name from different attached SDKs).
        PyClass byQualified = findByQualifiedNameSafe(name, project);
        if (byQualified != null) {
            return byQualified;
        }

        // Priority 2: same but for the standard robot.libraries.<Name> location.
        // The first call may already have hit it if `name` was fully-qualified, but we
        // also retry for the bare `Name` input (e.g. "BuiltIn" -> "robot.libraries.BuiltIn").
        if (!name.startsWith("robot.libraries.")) {
            PyClass robotLib = findByQualifiedNameSafe("robot.libraries." + name, project);
            if (robotLib != null) {
                return robotLib;
            }
        }

        // Priority 3: fall back to iterating every class that matches the short name
        // (preserves the original behavior for non-robot libraries and edge cases where
        // the qualified name is not available). The selection here is deterministic so
        // that on 2026.x the wrong `BuiltIn` from a venv shadow is no longer picked.
        Collection<PyClass> classes = safeFindClass(shortName, project);
        return selectFromCandidates(classes, name, shortName);
    }

    /**
     * Runs {@code PyClassNameIndex.findByQualifiedName} inside a read-action and returns
     * the first hit, or {@code null} if there is no match (or the call throws, mirroring
     * the defensive behavior of {@link #safeFindClass}).
     */
    @Nullable
    private static PyClass findByQualifiedNameSafe(@NotNull String qualifiedName, @NotNull Project project) {
        return ReadAction.compute(() -> {
            try {
                List<PyClass> hits = PyClassNameIndex.findByQualifiedName(qualifiedName, project, GlobalSearchScope.allScope(project));
                if (hits.isEmpty()) {
                    return null;
                }
                // Prefer a hit that lives under the robot.libraries package layout if
                // multiple SDKs / venvs are attached (otherwise any of them is fine).
                for (PyClass hit : hits) {
                    if (isInRobotLibrariesPath(hit)) {
                        return hit;
                    }
                }
                return hits.get(0);
            } catch (NullPointerException | ClassCastException e) {
                e.printStackTrace();
                return null;
            }
        });
    }

    /**
     * Picks the best {@link PyClass} from a collection returned by
     * {@code PyClassNameIndex.find(shortName, ...)} using a deterministic priority chain.
     */
    @Nullable
    private static PyClass selectFromCandidates(@NotNull Collection<PyClass> classes, @NotNull String name, @NotNull String shortName) {
        // 3a. Exact qualified-name match (e.g. "BuiltIn" or "robot.libraries.BuiltIn").
        // 3b. Qualified name ends with the dotted form "<name>.<shortName>" AND the
        //     containing file lives under robot/libraries/ — this disambiguates
        //     "robot.libraries.BuiltIn.BuiltIn" from "mypkg.BuiltIn.BuiltIn".
        // 3c. Qualified name starts with "robot.libraries." — the standard Robot
        //     Framework location. Tie-break by path so the SDK attached to the active
        //     project wins over a different venv's shadow.
        // 3d. Last resort: simple-name match (preserves the original fallback so we
        //     still resolve user-defined libraries whose qualified name is unavailable).
        PyClass dottedInRobot = null;
        PyClass inRobotLib = null;
        PyClass matchedByName = null;
        for (PyClass pyClass : classes) {
            String qName = pyClass.getQualifiedName();
            if (qName != null) {
                if (qName.equals(name)) {
                    return pyClass;
                }
                if (qName.equals(name + "." + shortName) && isInRobotLibrariesPath(pyClass)) {
                    if (dottedInRobot == null) {
                        dottedInRobot = pyClass;
                    }
                }
                if (qName.startsWith("robot.libraries.")) {
                    if (inRobotLib == null) {
                        inRobotLib = pyClass;
                    }
                }
            }
            String className = pyClass.getName();
            if (className != null && className.equals(name) && matchedByName == null) {
                matchedByName = pyClass;
            }
        }
        if (dottedInRobot != null) {
            return dottedInRobot;
        }
        if (inRobotLib != null) {
            return inRobotLib;
        }
        return matchedByName;
    }

    /**
     * Returns true if the given class's containing file appears to live under the
     * Robot Framework library source layout. We match on the path rather than the
     * qualified name because in 2026.x the same qualified name can be returned by
     * multiple attached SDKs / venvs and we want the one that is in the canonical
     * Robot Framework source tree.
     */
    private static boolean isInRobotLibrariesPath(@Nullable PyClass pyClass) {
        if (pyClass == null) {
            return false;
        }
        PsiFile containingFile = pyClass.getContainingFile();
        if (containingFile == null) {
            return false;
        }
        VirtualFile vf = containingFile.getVirtualFile();
        if (vf == null) {
            return false;
        }
        String path = vf.getPath();
        if (path == null) {
            return false;
        }
        // Normalize Windows backslashes; case-insensitive on Windows-style paths.
        String normalized = path.replace('\\', '/').toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("robot/libraries/");
    }

    @NotNull
    private static String getShortName(@NotNull String name) {
        int pos = name.lastIndexOf(".");
        return pos > 0 ? name.substring(pos + 1) : name;
    }

//    private static synchronized boolean hasPython(Project project) {
//        if (hasPython == null) {
//            hasPython = detectPython(project);
//        }
//        return hasPython;
//    }
//
//    private static boolean detectPython(Project project) {
//        if (PlatformUtils.isPyCharm()) {
//            return true;
//        } else {
//            String pluginId = PlatformUtils.isCommunityEdition() ? PYTHON_PLUGIN_CE : PYTHON_PLUGIN_U;
//            PluginId pythonPluginId = PluginId.getId(pluginId);
//            IdeaPluginDescriptor pythonPlugin = PluginManagerCore.getPlugin(pythonPluginId);
//            if (pythonPlugin != null && pythonPlugin.isEnabled()) {
//                debug(project, String.format("python support enabled by '%s'", pluginId));
//                return true;
//            }
//            debug(project, String.format("no python support found, '%s' is not present/enabled.", pluginId));
//            if (PlatformUtils.isIntelliJ()) {
//                Notifications.Bus.notify(new Notification("intellibot.python",
//                        RobotBundle.message("plugin.python.missing.title"),
//                        RobotBundle.message("plugin.python.missing"),
//                        NotificationType.WARNING));
//            }
//            return false;
//        }
//    }

    @NotNull
    private static Collection<PyClass> safeFindClass(@NotNull String name, @NotNull Project project) {
        return ReadAction.compute(() -> {
            try {
                return PyClassNameIndex.find(name, project, true);
            } catch (NullPointerException | ClassCastException e) {
                e.printStackTrace();
                // Handle the error gracefully
                return Collections.emptyList();
            }
        });
    }

    @NotNull
    private static Collection<PyTargetExpression> safeFindVariable(@NotNull String name, @NotNull Project project) {
        try {
            return PyVariableNameIndex.find(name, project, null);
        } catch (NullPointerException | ClassCastException e) {
            e.printStackTrace();
            // seems to happen if python plugin dependency is not right in this project
            return Collections.emptyList();
        }
    }

    public static String mapRobotKeywordToPythonFunction(String keyword) {
        // Convert to lowercase
        String normalized = keyword.toLowerCase();

        // Replace spaces, hyphens, or other delimiters with underscores
        normalized = normalized.replaceAll("[\\s\\-]+", "_");

        // Remove any characters that are not alphanumeric or underscores
        normalized = normalized.replaceAll("[^a-zA-Z0-9_]", "");

        return normalized;
    }
}
