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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
     * Like {@link #findClass}, but returns every {@link PyClass} that could plausibly
     * resolve {@code name}, ordered by preference (canonical robot.libraries hits
     * first, then exact qualified-name matches, then everything else in index
     * order). Used by poly-variant references so that when multiple SDKs / venvs
     * expose the same class the IDE can present a "Multiple definitions found"
     * chooser instead of silently jumping to whichever hit the index returned first.
     */
    @NotNull
    public static List<PyClass> findClasses(@NotNull String name, @NotNull Project project) {
        String shortName = getShortName(name);
        List<PyClass> ordered = new ArrayList<>();
        Set<PyClass> seen = new HashSet<>();

        // Priority 1 + 2: exact qualified-name matches (preferring robot.libraries).
        List<PyClass> exact = findByQualifiedNameSafeAll(name, project);
        for (PyClass hit : exact) {
            if (seen.add(hit)) {
                ordered.add(hit);
            }
        }
        if (!name.startsWith("robot.libraries.")) {
            for (PyClass hit : findByQualifiedNameSafeAll("robot.libraries." + name, project)) {
                if (seen.add(hit)) {
                    ordered.add(hit);
                }
            }
        }
        // Priority 3: candidates that match the short name. Reuse the same priority
        // chain as the single-result path so the chooser shows the "canonical" hit
        // first while still exposing any robot.libraries shadow. Stubs are filtered
        // here too: PyClassNameIndex.find(shortName, project, true) returns
        // typeshed classes for every type with a matching simple name (e.g. an
        // `openpyxl.descriptors.base.DateTime` class for a `Library DateTime` import),
        // and we must not let those reach the chooser.
        Collection<PyClass> classes = safeFindClass(shortName, project);
        for (PyClass hit : classes) {
            if (isStubClass(hit)) {
                continue;
            }
            if (seen.add(hit)) {
                ordered.add(hit);
            }
        }
        return ordered;
    }

    /**
     * Wraps {@code PyClassNameIndex.findByQualifiedName} in a read-action and returns
     * every match (or empty when the call throws / yields nothing). Used by
     * {@link #findClasses} to collect qualified-name candidates across attached SDKs.
     */
    @NotNull
    private static List<PyClass> findByQualifiedNameSafeAll(@NotNull String qualifiedName, @NotNull Project project) {
        return ReadAction.compute(() -> {
            try {
                List<PyClass> hits = PyClassNameIndex.findByQualifiedName(qualifiedName, project, GlobalSearchScope.allScope(project));
                // Filter out auto-generated stubs (typeshed / PyCharm python_stubs).
                // These would otherwise be returned before the real SDK classes and
                // either pollute the chooser or — when only one survives — be picked
                // as the sole target (e.g. openpyxl's typeshed `DateTime` instead of
                // the real robot.libraries.DateTime module).
                List<PyClass> real = new ArrayList<>(hits.size());
                for (PyClass hit : hits) {
                    if (!isStubClass(hit)) {
                        real.add(hit);
                    }
                }
                // Prefer the robot.libraries source layout (if any) but keep the others
                // so the chooser shows them too — same logic as the single-result path.
                List<PyClass> robotFirst = new ArrayList<>(real.size());
                List<PyClass> rest = new ArrayList<>(real.size());
                for (PyClass hit : real) {
                    if (isInRobotLibrariesPath(hit)) {
                        robotFirst.add(hit);
                    } else {
                        rest.add(hit);
                    }
                }
                robotFirst.addAll(rest);
                return robotFirst;
            } catch (NullPointerException | ClassCastException e) {
                e.printStackTrace();
                return Collections.emptyList();
            }
        });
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
                // Skip auto-generated skeleton / typeshed stubs: PyCharm creates `.pyi`
                // files in these directories for every imported type and the IDE ends
                // up indexing classes there as if they were real source. Returning a
                // stub would land the user on a misleading file (e.g. the openpyxl
                // typeshed stub for `DateTime` instead of the real
                // `robot.libraries.DateTime` module).
                List<PyClass> real = new ArrayList<>(hits.size());
                for (PyClass hit : hits) {
                    if (!isStubClass(hit)) {
                        real.add(hit);
                    }
                }
                if (real.isEmpty()) {
                    return null;
                }
                // Prefer a hit that lives under the robot.libraries package layout if
                // multiple SDKs / venvs are attached (otherwise any of them is fine).
                for (PyClass hit : real) {
                    if (isInRobotLibrariesPath(hit)) {
                        return hit;
                    }
                }
                return real.get(0);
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

    /**
     * Returns true if the given class's containing file lives inside one of the
     * Python plugin's auto-generated skeleton directories (PyCharm creates these
     * stubs for every type that lacks a real source file). They are not
     * authoritative and must not win resolution over real SDK sources. Specifically
     * a class named {@code DateTime} from a typeshed stub for
     * {@code openpyxl.descriptors.base} would otherwise be picked before the real
     * {@code robot.libraries.DateTime} module.
     */
    private static boolean isStubPath(@Nullable String path) {
        if (path == null) {
            return false;
        }
        String normalized = path.replace('\\', '/').toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("/python_stubs/")
                || normalized.contains("/typeshed/stubs/")
                || normalized.contains("/typeshed-fallback/")
                || normalized.contains("/helpers/typeshed/");
    }

    private static boolean isStubClass(@Nullable PyClass pyClass) {
        if (pyClass == null) {
            return false;
        }
        PsiFile containingFile = pyClass.getContainingFile();
        if (containingFile == null) {
            return false;
        }
        VirtualFile vf = containingFile.getVirtualFile();
        return vf != null && isStubPath(vf.getPath());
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
