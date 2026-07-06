package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WSLCommandLineOptions;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.jetbrains.python.sdk.PythonSdkUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Detects whether a {@link Sdk} runs inside WSL, and (when so) patches
 * an assembled {@link GeneralCommandLine} via
 * {@link WSLDistribution#patchCommandLine} so the IDE handles paths,
 * working directory and environment uniformly with how the Python
 * plugin runs WSL interpreters.
 *
 * <p>Path conversion is intentionally delegated to JetBrains WSL APIs.
 * The plugin only decides whether a given {@link Sdk} should be
 * launched through WSL.
 */
public class RobotWslPathMapper {

    /** POSIX-form UNC prefix used by some IDE / tooling paths. */
    private static final String POSIX_WSL_PREFIX = "//wsl.localhost/";

    private final boolean enabled;
    private final @Nullable WSLDistribution distribution;

    private RobotWslPathMapper(boolean enabled, @Nullable WSLDistribution distribution) {
        this.enabled = enabled;
        this.distribution = distribution;
    }

    /**
     * Converts a Windows-style absolute path ({@code C:\Users\foo\bar})
     * to its WSL interop equivalent ({@code /mnt/c/Users/foo/bar}) so a
     * host-side file written under {@link System#getProperty "java.io.tmpdir"}
     * can still be referenced from a Linux process running inside WSL.
     *
     * <p>Returns {@code null} when the input is not a Windows-style path
     * or when this mapper is not enabled.
     */
    public @Nullable String toWslInteropPath(@Nullable String hostPath) {
        if (!enabled || hostPath == null || hostPath.length() < 3) {
            return null;
        }
        char drive = hostPath.charAt(0);
        if (hostPath.charAt(1) != ':' || (hostPath.charAt(2) != '\\' && hostPath.charAt(2) != '/')) {
            return null;
        }
        if (!((drive >= 'A' && drive <= 'Z') || (drive >= 'a' && drive <= 'z'))) {
            return null;
        }
        String rest = hostPath.substring(2).replace('\\', '/');
        return "/mnt/" + Character.toLowerCase(drive) + rest;
    }

    public static @NotNull RobotWslPathMapper create(@Nullable Project project, @Nullable Sdk sdk) {
        if (project == null || sdk == null) {
            return disabled();
        }
        if (!PythonSdkUtil.isRemote(sdk)) {
            return disabled();
        }

        String projectBase = project.getBasePath();
        if (projectBase == null) {
            return disabled();
        }

        WSLDistribution detected = null;
        WslPath wslPath = WslPath.parseWindowsUncPath(projectBase);
        if (wslPath != null) {
            detected = resolveDistribution(wslPath);
        } else if (WslPath.isWslUncPath(projectBase)) {
            detected = WslPath.getDistributionByWindowsUncPath(projectBase);
        }

        if (detected == null) {
            return disabled();
        }

        return new RobotWslPathMapper(true, detected);
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Returns the WSL distribution associated with this mapper, or
     * {@code null} when WSL handling is not active.
     */
    public @Nullable WSLDistribution getDistribution() {
        return distribution;
    }

    /**
     * If this mapper is enabled, applies
     * {@link WSLDistribution#patchCommandLine} so the IDE starts the
     * process inside the WSL distribution and maps paths/workdir/env
     * consistently. Otherwise returns the {@code commandLine} unchanged.
     *
     * @param ideWorkDir the IDE-visible project base directory. Will be
     *                   translated to its WSL runtime equivalent before
     *                   being passed as the remote working directory.
     */
    public <T extends GeneralCommandLine> T patch(@NotNull T commandLine,
                                                   @Nullable Project project,
                                                   @Nullable String ideWorkDir) {
        if (!enabled || distribution == null) {
            return commandLine;
        }
        WSLCommandLineOptions options = new WSLCommandLineOptions();
        String runtimeWorkDir = toRuntimePath(ideWorkDir);
        if (runtimeWorkDir != null && !runtimeWorkDir.isEmpty() && runtimeWorkDir.startsWith("/")) {
            options.setRemoteWorkingDirectory(runtimeWorkDir);
        }
        try {
            //noinspection unchecked
            return (T) distribution.patchCommandLine(commandLine, project, options);
        } catch (Throwable t) {
            return commandLine;
        }
    }

    /**
     * Maps an IDE-visible path to its WSL-runtime equivalent. Supports
     * Windows-form UNC ({@code \\wsl.localhost\<distro>\...}), POSIX-form
     * UNC ({@code //wsl.localhost/<distro>/...}) and paths already on the
     * WSL filesystem. Returns the input unchanged when this mapper is
     * disabled or the input is not a recognizable WSL UNC.
     */
    public @Nullable String toRuntimePath(@Nullable String idePath) {
        if (!enabled || idePath == null || idePath.isEmpty()) {
            return idePath;
        }
        String normalized = idePath.trim();

        // 1) Windows-form UNC: backslash wsl.localhost <distro> backslash home backslash user file
        WslPath uncPath = WslPath.parseWindowsUncPath(normalized);
        if (uncPath != null) {
            String linuxPath = uncPath.getLinuxPath();
            if (linuxPath == null || linuxPath.isEmpty()) return "/";
            return normalizeLinux(linuxPath);
        }

        // 2) POSIX-form UNC: //wsl.localhost/<distro>/home/user/...
        //    Some IDE/tooling passes the share in POSIX rather than
        //    Windows UNC form. Strip the prefix and return the Linux path
        //    inside the distribution.
        if (normalized.startsWith(POSIX_WSL_PREFIX)) {
            int start = POSIX_WSL_PREFIX.length();
            int distroEnd = normalized.indexOf('/', start);
            if (distroEnd > start) {
                String linuxPath = normalized.substring(distroEnd);
                return linuxPath.isEmpty() ? "/" : normalizeLinux(linuxPath);
            }
        }

        // 3) Already a Linux path (or any other form) — leave as is.
        return normalized;
    }

    /**
     * Normalizes a Linux path string so that it matches what
     * {@code os.path.realpath} would return inside the WSL distribution.
     * Resolves {@code .} and {@code ..} segments and collapses repeated
     * separators. Used so the path the IDE registers with the debugger
     * listener lines up with the path the running Robot process actually
     * resolves when it pauses.
     */
    private static @NotNull String normalizeLinux(@NotNull String linuxPath) {
        String s = linuxPath.replace('\\', '/');
        java.nio.file.Path resolved = java.nio.file.Paths.get("/").resolve(s).normalize();
        return resolved.toString();
    }

    /**
     * Normalizes a runtime-side path string to a comparable Linux path.
     * Used by debugger breakpoint matching.
     */
    public @NotNull String normalizeRuntimePath(@NotNull String path) {
        String normalized = path.replace('\\', '/');
        if (normalized.startsWith("//") && !normalized.startsWith("//wsl.localhost/")) {
            normalized = "/" + normalized.substring(2);
        }
        while (normalized.contains("//")) {
            normalized = normalized.replace("//", "/");
        }
        return normalized;
    }

    /**
     * Maps a runtime-side path back to an IDE-visible path. Returns the
     * input unchanged when conversion is not possible. Used by debugger
     * stop-event resolution (runtime → IDE direction).
     */
    public @Nullable String toIdePath(@Nullable String runtimePath) {
        if (!enabled || distribution == null || runtimePath == null || runtimePath.isEmpty()) {
            return runtimePath;
        }
        try {
            String mapped = distribution.getWindowsPath(runtimePath);
            return mapped != null && !mapped.isEmpty() ? mapped : runtimePath;
        } catch (Throwable t) {
            return runtimePath;
        }
    }

    private static @NotNull RobotWslPathMapper disabled() {
        return new RobotWslPathMapper(false, null);
    }

    /**
     * Resolves the runtime {@link WSLDistribution} associated with a {@link WslPath}.
     * Falls back to constructing one by id when the platform helper is unavailable.
     */
    private static @Nullable WSLDistribution resolveDistribution(@NotNull WslPath wslPath) {
        try {
            WSLDistribution dist = wslPath.getDistribution();
            if (dist != null) {
                return dist;
            }
        } catch (Throwable ignored) {
            // some distributions need a lazy init that may throw
        }
        try {
            return new WSLDistribution(wslPath.getDistributionId());
        } catch (Throwable ignored) {
            return null;
        }
    }
}