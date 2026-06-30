package com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy;

import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.PluginId;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Locates the pydevd files bundled inside the JetBrains Python plugin
 * (Ultimate or Community) and copies them into a temporary directory that
 * can be prepended to PYTHONPATH so the robot process can `import pydevd`.
 *
 * <p>This avoids forcing the user to {@code pip install pydevd-pycharm} —
 * the IDE has already paid that cost by shipping the Python plugin.
 *
 * <p>If neither Python plugin is installed the extractor returns null and
 * callers must degrade gracefully (Python debug simply won't work; the
 * Robot keyword-level debug path is unaffected).
 */
public final class PydevdFilesExtractor {

    private static final Logger LOG = Logger.getInstance(PydevdFilesExtractor.class);

    // Plugin IDs of the two JetBrains Python plugins.
    private static final String PYCHARM_PYTHON_PLUGIN = "Pythonid";        // Ultimate
    private static final String COMMUNITY_PY_PLUGIN   = "PythonCore";      // Community

    /** Sub-path inside the Python plugin that contains the pydev helpers. */
    private static final String PYDEV_HELPERS = "helpers/pydev";

    private PydevdFilesExtractor() {}

    /**
     * @return absolute path to a directory containing the pydevd files, or
     *         {@code null} if the JetBrains Python plugin is not installed
     *         or its helpers cannot be located.
     */
    public static @Nullable Path extract() {
        Path source = findPydevSourceDir();
        if (source == null) {
            LOG.info("PydevdFilesExtractor: JetBrains Python plugin not found; Python debug disabled");
            return null;
        }
        try {
            Path target = Files.createTempDirectory("rf-pydevd-");
            // Copy recursively, preserving structure.
            copyDirectory(source, target);
            // Also copy the IDE's wrapper script next to pydevd so the
            // runner can invoke it directly without PYTHONPATH gymnastics.
            copyWrapperScript(target);
            LOG.info("PydevdFilesExtractor: extracted pydevd to " + target);
            return target;
        } catch (IOException e) {
            LOG.warn("PydevdFilesExtractor: copy failed — " + e.getMessage());
            return null;
        }
    }

    private static void copyWrapperScript(Path target) throws IOException {
        // The wrapper lives in the bundled resources — read it and write
        // it next to the extracted pydevd. We do this from the plugin
        // JAR via a resource stream so it works in dev mode too.
        java.io.InputStream in = PydevdFilesExtractor.class.getClassLoader()
                .getResourceAsStream("debugger/rf_pydevd_wrapper.py");
        if (in == null) {
            LOG.warn("PydevdFilesExtractor: rf_pydevd_wrapper.py not found in resources");
            return;
        }
        Path dest = target.resolve("rf_pydevd_wrapper.py");
        try (java.io.InputStream src = in) {
            Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static @Nullable Path findPydevSourceDir() {
        // 1) Try the Community Python plugin first (lighter, more common).
        Path dir = findPydevDirForPlugin(COMMUNITY_PY_PLUGIN);
        if (dir != null) return dir;
        // 2) Then Ultimate.
        return findPydevDirForPlugin(PYCHARM_PYTHON_PLUGIN);
    }

    private static @Nullable Path findPydevDirForPlugin(String pluginId) {
        try {
            PluginId id = PluginId.getId(pluginId);
            if (id == null) return null;
            // Use the descriptor's path — works in both production IDE and dev mode.
            com.intellij.ide.plugins.IdeaPluginDescriptor descriptor = PluginManager.getPlugin(id);
            if (descriptor == null) return null;
            Path pluginPath = descriptor.getPluginPath();
            if (pluginPath == null) return null;
            // The descriptor path may be a JAR or a directory. Resolve the
            // helpers directory as a sibling of the plugin's lib/ folder.
            Path candidate = pluginPath.resolve(PYDEV_HELPERS);
            if (Files.isDirectory(candidate)) return candidate;
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static void copyDirectory(Path src, Path dst) throws IOException {
        try (java.util.stream.Stream<Path> stream = Files.walk(src)) {
            stream.forEach(source -> {
                try {
                    Path dest = dst.resolve(src.relativize(source).toString());
                    if (Files.isDirectory(source)) {
                        Files.createDirectories(dest);
                    } else {
                        Files.createDirectories(dest.getParent());
                        Files.copy(source, dest, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        } catch (RuntimeException e) {
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            throw e;
        }
    }

    /** For tests — returns the candidate directory without copying. */
    static @Nullable Path probeForTesting() {
        return findPydevSourceDir();
    }
}
