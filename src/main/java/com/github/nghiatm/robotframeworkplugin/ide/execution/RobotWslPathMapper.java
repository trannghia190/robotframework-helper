package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.jetbrains.python.sdk.PythonSdkUtil;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Paths;
import java.util.regex.Pattern;
import java.lang.reflect.Method;

/**
 * Maps IDE-visible paths to WSL runtime paths (and back) for projects opened
 * via \\wsl.localhost / //wsl.localhost while using a WSL-backed Python SDK.
 *
 * <p>Detection and conversion are delegated to JetBrains WSL APIs
 * ({@link WslPath}, {@link WSLDistribution}). Avoids depending on
 * Python-plugin SDK additional data so the plugin stays binary compatible
 * across IntelliJ platform releases.
 */
public class RobotWslPathMapper {

    private static final Pattern WINDOWS_DRIVE_PATH = Pattern.compile("^[A-Za-z]:[\\\\/].*");

    private final boolean enabled;
    private final @Nullable WSLDistribution distribution;

    private RobotWslPathMapper(boolean enabled, @Nullable WSLDistribution distribution) {
        this.enabled = enabled;
        this.distribution = distribution;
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

    public @Nullable String toRuntimePath(@Nullable String idePath) {
        if (!enabled || StringUtils.isBlank(idePath)) {
            return idePath;
        }

        String normalized = idePath.trim();

        // 1) Already a Linux path → no conversion needed.
        if (normalized.startsWith("/")) {
            return normalized;
        }

        // 2) UNC \\wsl.localhost\... / \\wsl$\... — let JetBrains parse it.
        WslPath uncPath = WslPath.parseWindowsUncPath(normalized);
        if (uncPath != null) {
            String linuxPath = uncPath.getLinuxPath();
            return StringUtils.isBlank(linuxPath) ? "/" : linuxPath;
        }

        // 3) Windows drive letter → delegate to WSLDistribution.
        if (isWindowsDrivePath(normalized) && distribution != null) {
            String mapped = invokeGetWslPath(distribution, normalized);
            if (StringUtils.isNotBlank(mapped)) {
                return mapped;
            }
        }

        return normalized;
    }

    public @Nullable String toIdePath(@Nullable String runtimePath) {
        if (!enabled || StringUtils.isBlank(runtimePath)) {
            return runtimePath;
        }

        String normalized = normalizeRuntimePath(runtimePath);

        // Delegate to WSLDistribution for Linux → Windows/UNC translation.
        if (distribution != null) {
            String mapped = distribution.getWindowsPath(normalized);
            if (StringUtils.isNotBlank(mapped)) {
                return mapped;
            }
        }

        return runtimePath;
    }

    public @NotNull String normalizeRuntimePath(@NotNull String path) {
        if (!enabled) {
            return path;
        }
        String normalized = path.replace('\\', '/');
        if (normalized.isEmpty()) {
            return normalized;
        }
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        if (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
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

    private static boolean isWindowsDrivePath(@NotNull String path) {
        return WINDOWS_DRIVE_PATH.matcher(path).matches();
    }

    /**
     * Invokes {@code WSLDistribution.getWslPath(Path)} when present
     * (IntelliJ 2024.2+) and falls back to {@code getWslPath(String)}
     * (IntelliJ 2023.x) using reflection so this class is binary
     * compatible with both.
     */
    private static @Nullable String invokeGetWslPath(@NotNull WSLDistribution distribution, @NotNull String windowsPath) {
        try {
            Method m = WSLDistribution.class.getMethod("getWslPath", java.nio.file.Path.class);
            Object result = m.invoke(distribution, Paths.get(windowsPath));
            return result != null ? result.toString() : null;
        } catch (NoSuchMethodException ignored) {
            try {
                Method fallback = WSLDistribution.class.getMethod("getWslPath", String.class);
                Object result = fallback.invoke(distribution, windowsPath);
                return result != null ? result.toString() : null;
            } catch (Throwable t) {
                return null;
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static @NotNull RobotWslPathMapper disabled() {
        return new RobotWslPathMapper(false, null);
    }
}