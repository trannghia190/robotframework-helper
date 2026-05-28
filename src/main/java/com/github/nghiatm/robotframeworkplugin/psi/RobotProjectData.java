package com.github.nghiatm.robotframeworkplugin.psi;

import com.github.nghiatm.robotframeworkplugin.psi.element.DefinedVariable;
import com.github.nghiatm.robotframeworkplugin.psi.element.RobotFile;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.util.containers.MultiMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import static java.util.Collections.emptyList;

/**
 * @author
 * @since 2019-10-31
 */

public class RobotProjectData {
    private Collection<DefinedVariable> GLOBAL_DEFAULT_VARIABLES = null;
    private Collection<DefinedVariable> BUILT_IN_VARIABLES = null;
    private final Map<String, PsiElement> FILE_CACHE = new WeakHashMap<>();
    private final Map<PsiElement, SmartPsiElementPointer<PsiElement>> pointerMap = new WeakHashMap<>();
    private final Map<String, SmartPsiElementPointer<PsiElement>> resolutionCache = new HashMap<>();
    private final Set<String> negativeResolutionCache = new HashSet<>();
    private final Map<String, List<SmartPsiElementPointer<RobotFile>>> externalFolderCache = new HashMap<>();
    private final Set<String> negativeExternalFolderCache = new HashSet<>();
    private final MultiMap<PsiElement, String> FILE_NAMES = MultiMap.createSet();

    private static final Object NULL_SENTINEL = new Object();

    public static final class ResolutionCacheValue {
        private final boolean present;
        private final PsiElement element;

        private ResolutionCacheValue(boolean present, @Nullable PsiElement element) {
            this.present = present;
            this.element = element;
        }

        public static ResolutionCacheValue miss() {
            return new ResolutionCacheValue(false, null);
        }

        public static ResolutionCacheValue hit(@Nullable PsiElement element) {
            return new ResolutionCacheValue(true, element);
        }

        public boolean isPresent() {
            return present;
        }

        @Nullable
        public PsiElement getElement() {
            return element;
        }
    }

    public static RobotProjectData getInstance(Project project) {
        return project.getService(RobotProjectData.class);
    }

    public Collection<DefinedVariable> projectGlobalDefaultVariables() {
        return this.GLOBAL_DEFAULT_VARIABLES;
    }
    public synchronized void setProjectGlobalDefaultVariables(Collection<DefinedVariable> variables) {
        this.GLOBAL_DEFAULT_VARIABLES = variables;
    }

    public Collection<DefinedVariable> builtInVariables() {
        return this.BUILT_IN_VARIABLES;
    }
    public synchronized void setBuiltInVariables(Collection<DefinedVariable> variables) {
        this.BUILT_IN_VARIABLES = variables;
    }


    @Nullable
    public synchronized PsiElement getFromCache(@NotNull String value) {
        PsiElement result = FILE_CACHE.get(value);
        if (result != null && !result.isValid()) {
            SmartPsiElementPointer<PsiElement> pointer = pointerMap.remove(result);
            if (pointer == null) {
                FILE_CACHE.remove(value);
                return null;
            }
            PsiElement restored = pointer.getElement();
            if (restored == null || !restored.isValid()) {
                FILE_CACHE.remove(value);
                return null;
            }
            FILE_CACHE.put(value, restored);
            pointerMap.put(restored, pointer);
            return restored;
        }
        return result;
    }

    public synchronized void addToCache(@NotNull PsiElement element, @NotNull String value) {
        SmartPsiElementPointer<PsiElement> pointer = SmartPointerManager.getInstance(element.getProject()).createSmartPsiElementPointer(element);
        pointerMap.put(element, pointer);
        FILE_CACHE.put(value, element);
    }

    @NotNull
    public synchronized ResolutionCacheValue getResolutionFromCache(@NotNull String key) {
        if (negativeResolutionCache.contains(key)) {
            return ResolutionCacheValue.hit(null);
        }
        SmartPsiElementPointer<PsiElement> pointer = resolutionCache.get(key);
        if (pointer == null) {
            return ResolutionCacheValue.miss();
        }
        PsiElement element = pointer.getElement();
        if (element == null || !element.isValid()) {
            resolutionCache.remove(key);
            return ResolutionCacheValue.miss();
        }
        return ResolutionCacheValue.hit(element);
    }

    public synchronized void cacheResolution(@NotNull String key, @Nullable PsiElement element) {
        if (element == null) {
            resolutionCache.remove(key);
            negativeResolutionCache.add(key);
            return;
        }
        negativeResolutionCache.remove(key);
        resolutionCache.put(key, SmartPointerManager.getInstance(element.getProject()).createSmartPsiElementPointer(element));
    }

    public synchronized void clearResolutionCaches() {
        resolutionCache.clear();
        negativeResolutionCache.clear();
        externalFolderCache.clear();
        negativeExternalFolderCache.clear();
    }

    public synchronized void clearResolutionCachesForFile(@Nullable String filePath) {
        if (filePath == null || filePath.isBlank()) {
            clearResolutionCaches();
            return;
        }
        String prefix = filePath + "::";
        resolutionCache.keySet().removeIf(key -> key.startsWith(prefix));
        negativeResolutionCache.removeIf(key -> key.startsWith(prefix));
    }

    @NotNull
    public synchronized List<RobotFile> getExternalRobotFiles(@NotNull String folderKey) {
        if (negativeExternalFolderCache.contains(folderKey)) {
            return emptyList();
        }
        List<SmartPsiElementPointer<RobotFile>> pointers = externalFolderCache.get(folderKey);
        if (pointers == null) {
            return emptyList();
        }
        List<RobotFile> results = new ArrayList<>();
        boolean stale = false;
        for (SmartPsiElementPointer<RobotFile> pointer : pointers) {
            RobotFile file = pointer.getElement();
            if (file == null || !file.isValid()) {
                stale = true;
                continue;
            }
            results.add(file);
        }
        if (stale && results.isEmpty()) {
            externalFolderCache.remove(folderKey);
            return emptyList();
        }
        return results;
    }

    public synchronized boolean hasExternalRobotFolderCache(@NotNull String folderKey) {
        return externalFolderCache.containsKey(folderKey) || negativeExternalFolderCache.contains(folderKey);
    }

    public synchronized void cacheExternalRobotFiles(@NotNull Project project, @NotNull String folderKey, @NotNull List<RobotFile> files) {
        if (files.isEmpty()) {
            externalFolderCache.remove(folderKey);
            negativeExternalFolderCache.add(folderKey);
            return;
        }
        negativeExternalFolderCache.remove(folderKey);
        List<SmartPsiElementPointer<RobotFile>> pointers = new ArrayList<>(files.size());
        SmartPointerManager pointerManager = SmartPointerManager.getInstance(project);
        for (RobotFile file : files) {
            pointers.add(pointerManager.createSmartPsiElementPointer(file));
        }
        externalFolderCache.put(folderKey, pointers);
    }

    public synchronized void clearExternalFolderCache(@NotNull String folderKey) {
        externalFolderCache.remove(folderKey);
        negativeExternalFolderCache.remove(folderKey);
    }

    public synchronized void clearLookupCache(@Nullable String key) {
        FILE_CACHE.remove(key);
    }

    public synchronized void clearAllLookupCaches() {
        FILE_CACHE.clear();
        pointerMap.clear();
    }

    public synchronized String buildScopedCacheKey(@Nullable String filePath, @NotNull String identifier) {
        return (filePath == null ? "<project>" : filePath) + "::" + identifier;
    }

//    public synchronized void evict(@Nullable PsiElement element) {
//        if (element != null) {
//            Collection<String> keys = FILE_NAMES.remove(element);
//            if (keys != null) {
//                for (String key : keys) {
//                    FILE_CACHE.remove(key);
//                }
//            }
//        }
//    }
}