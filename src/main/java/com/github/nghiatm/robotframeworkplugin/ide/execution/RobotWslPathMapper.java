package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.wsl.WSLDistribution;
import com.intellij.execution.wsl.WslPath;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.util.PathMappingSettings;
import com.jetbrains.python.remote.PyRemoteSdkAdditionalDataBase;
import com.jetbrains.python.sdk.PythonSdkUtil;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Paths;
import java.util.regex.Pattern;

/**
 * Maps IDE-visible paths to WSL runtime paths (and back) for projects opened
 * via \\wsl.localhost / //wsl.localhost while using a WSL-backed Python SDK.
 *
 * <p>Delegates detection and conversion to JetBrains WSL APIs
 * ({@link WslPath}, {@link WSLDistribution}) and to user-defined path
 * mappings carried by {@link PyRemoteSdkAdditionalDataBase}.
 */
public class RobotWslPathMapper {

    private static final Pattern WINDOWS_DRIVE_PATH = Pattern.compile("^[A-Za-z]:[\\\\/].*");

    private final boolean enabled;
    private final @Nullable WSLDistribution distribution;
    private final @Nullable PathMappingSettings remotePathMappings;
    private final @Nullable String distroId;

    private RobotWslPathMapper(boolean enabled,
                               @Nullable WSLDistribution distribution,
                               @Nullable PathMappingSettings remotePathMappings,
                               @Nullable String distroId) {
        this.enabled = enabled;
        this.distribution = distribution;
        this.remotePathMappings = remotePathMappings;
        this.distroId = distroId;
    }

    public static @NotNull RobotWslPathMapper create(@Nullable Project project, @Nullable Sdk sdk) {
        if (project == null || sdk == null) {
            return disabled();
        }
        if (!PythonSdkUtil.isRemote(sdk)) {
            return disabled();
        }

        Object sdkData = sdk.getSdkAdditionalData();
        PyRemoteSdkAdditionalDataBase remoteData = null;
        if (sdkData instanceof PyRemoteSdkAdditionalDataBase) {
            remoteData = (PyRemoteSdkAdditionalDataBase) sdkData;
        }

        PathMappingSettings userMappings = remoteData != null ? remoteData.getPathMappings() : null;

        String projectBase = project.getBasePath();
        WSLDistribution detectedDistro = null;
        String detectedDistroId = null;

        if (projectBase != null) {
            WslPath wslPath = WslPath.parseWindowsUncPath(projectBase);
            if (wslPath != null) {
                detectedDistroId = wslPath.getDistributionId();
                detectedDistro = resolveDistribution(wslPath);
            } else if (WslPath.isWslUncPath(projectBase)) {
                WSLDistribution dist = WslPath.getDistributionByWindowsUncPath(projectBase);
                if (dist != null) {
                    detectedDistro = dist;
                    detectedDistroId = dist.getId();
                }
            }
        }

        if (detectedDistro == null) {
            return disabled();
        }

        return new RobotWslPathMapper(true, detectedDistro, userMappings, detectedDistroId);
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
            String mapped = distribution.getWslPath(Paths.get(normalized));
            if (StringUtils.isNotBlank(mapped)) {
                return mapped;
            }
        }

        // 4) User-defined path mappings on the remote SDK (e.g. /home/u → C:/Users/u).
        if (remotePathMappings != null && !remotePathMappings.isEmpty()) {
            String mapped = remotePathMappings.convertToRemote(normalized);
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

        // 1) User-defined mappings first — they take precedence over default WSL layout.
        if (remotePathMappings != null && !remotePathMappings.isEmpty()) {
            String mapped = remotePathMappings.convertToLocal(normalized);
            if (StringUtils.isNotBlank(mapped) && !mapped.equals(normalized)) {
                return mapped;
            }
        }

        // 2) Delegate to WSLDistribution for Linux → Windows/UNC translation.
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

    private static @NotNull RobotWslPathMapper disabled() {
        return new RobotWslPathMapper(false, null, null, null);
    }
}