package com.github.nghiatm.robotframeworkplugin.psi.util;

import com.github.nghiatm.robotframeworkplugin.psi.element.DefinedKeyword;
import com.github.nghiatm.robotframeworkplugin.psi.element.Heading;
import com.github.nghiatm.robotframeworkplugin.psi.element.RobotFileImpl;
import com.github.nghiatm.robotframeworkplugin.psi.element.RobotStatement;
import com.github.nghiatm.robotframeworkplugin.psi.element.Setting;
import com.github.nghiatm.robotframeworkplugin.psi.element.SettingType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

public class RobotUtil {

    public static Collection<DefinedKeyword> getTestCasesFromElement(@NotNull PsiElement element) {
        PsiFile psiFile = element.getContainingFile();
        if (psiFile instanceof RobotFileImpl) {
            List<DefinedKeyword> definedKeywords = new ArrayList<>();
            for(Heading heading: ((RobotFileImpl) psiFile).getHeadings()) {
                if (heading.containsTestCases()) {
                    definedKeywords.addAll(heading.getTestCases()) ;
                }
            }
            return definedKeywords;
        }
        return new LinkedHashSet<>();
    }

    /**
     * Collects every setting declared in the {@code *** Settings ***} section of the
     * given file.
     *
     * @param file the file to inspect.
     * @return the settings of the file, empty when it has no settings section.
     */
    @NotNull
    public static Collection<Setting> getSettings(@Nullable PsiFile file) {
        if (file == null) {
            return new LinkedHashSet<>();
        }
        Collection<Setting> results = new LinkedHashSet<>();
        for (Heading heading : getHeadings(file)) {
            if (!heading.isSettings()) {
                continue;
            }
            results.addAll(PsiTreeUtil.findChildrenOfType(heading, Setting.class));
        }
        return results;
    }

    /**
     * Finds the first setting of the given type in the {@code *** Settings ***}
     * section of the given file.
     *
     * @param file the file to inspect.
     * @param type the type of setting to look for.
     * @return the matching setting, or {@code null} when the file does not declare it.
     */
    @Nullable
    public static Setting findSetting(@Nullable PsiFile file, @NotNull SettingType type) {
        for (Setting setting : getSettings(file)) {
            if (setting.getType() == type) {
                return setting;
            }
        }
        return null;
    }

    /**
     * The custom suite name declared by a {@code Name} setting, if any.
     *
     * @param file the file to inspect.
     * @return the suite name, or {@code null} when the file declares no {@code Name} setting.
     */
    @Nullable
    public static String getSuiteName(@Nullable PsiFile file) {
        Setting setting = findSetting(file, SettingType.NAME);
        return setting == null ? null : setting.getSuiteName();
    }

    /**
     * Finds the Robot Framework file that describes the suite rooted at the given path.
     * <p>
     * A path pointing at a {@code .robot} file describes the suite itself. A path
     * pointing at a directory describes the suite created for that directory, whose
     * settings live in the directory's {@code __init__.robot} initialization file.
     *
     * @param project the project to look the file up in.
     * @param path the absolute path of the suite file or directory.
     * @return the file holding the suite settings, or {@code null} when it cannot
     *         be found in the project.
     */
    @Nullable
    public static PsiFile findSuiteFile(@NotNull Project project, @NotNull String path) {
        VirtualFile virtualFile = LocalFileSystem.getInstance().findFileByPath(path);
        if (virtualFile == null) {
            return null;
        }
        VirtualFile settingsFile = virtualFile;
        if (virtualFile.isDirectory()) {
            // Robot Framework reads a directory's suite settings from its
            // __init__.robot initialization file.
            settingsFile = virtualFile.findChild("__init__.robot");
            if (settingsFile == null) {
                return null;
            }
        }
        return PsiManager.getInstance(project).findFile(settingsFile);
    }

    /**
     * The tags declared by the suite-level tag settings ({@code Test Tags},
     * {@code Task Tags} and the deprecated {@code Force Tags} / {@code Default Tags}).
     *
     * @param file the file to inspect.
     * @return the suite-level tags, empty when the file declares none.
     */
    @NotNull
    public static List<String> getSuiteTags(@Nullable PsiFile file) {
        List<String> results = new ArrayList<>();
        for (Setting setting : getSettings(file)) {
            SettingType type = setting.getType();
            if (type == SettingType.TEST_TAGS || type == SettingType.TASK_TAGS
                    || type == SettingType.FORCE_TAGS || type == SettingType.DEFAULT_TAGS) {
                results.addAll(setting.getTags());
            }
        }
        return results;
    }

    /**
     * The tags declared by the {@code Keyword Tags} setting, which apply to every
     * keyword in the local {@code *** Keywords ***} section.
     *
     * @param file the file to inspect.
     * @return the keyword tags, empty when the file declares none.
     */
    @NotNull
    public static List<String> getKeywordTags(@Nullable PsiFile file) {
        Setting setting = findSetting(file, SettingType.KEYWORD_TAGS);
        return setting == null ? new ArrayList<>() : setting.getTags();
    }

    @NotNull
    private static Collection<Heading> getHeadings(@Nullable PsiFile file) {
        if (file instanceof RobotFileImpl) {
            return ((RobotFileImpl) file).getHeadings();
        }
        return new LinkedHashSet<>();
    }

    public static boolean isTestCaseChildren(PsiElement element){
        PsiElement parent= element.getParent();
        if(parent != null && element.getText().trim().toLowerCase().startsWith("*** test case")
                || element.getText().trim().toLowerCase().startsWith("*** task")){
            return true;
        }else if(parent == null) {
            return false;
        }else {
            return isTestCaseChildren(parent);
        }
    }

    public static boolean isChildOf(PsiElement element, Class<? extends RobotStatement> type){
        PsiElement parent= element.getParent();
        if(type.isInstance(element)){
            return true;
        }else if(parent == null) {
            return false;
        }else {
            return isChildOf(parent, type);
        }
    }
}
