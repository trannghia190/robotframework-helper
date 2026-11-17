package com.github.nghiatm.robotframeworkplugin.ide.action;

import com.github.nghiatm.robotframeworkplugin.ide.execution.RobotConfigurationType;
import com.github.nghiatm.robotframeworkplugin.ide.execution.RobotRunConfiguration;
import com.github.nghiatm.robotframeworkplugin.psi.RobotFeatureFileType;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinitionImpl;
import com.github.nghiatm.robotframeworkplugin.psi.element.Setting;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.ExecutorRegistry;
import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.LangDataKeys;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.stream.Collectors;

import static com.github.nghiatm.robotframeworkplugin.ide.action.PabotRunActionGroup.getDisplayName;
import static com.github.nghiatm.robotframeworkplugin.ide.execution.RobotRunnerConfigurationProducer.getTestCaseName;
import static com.github.nghiatm.robotframeworkplugin.psi.util.RobotUtil.isTestCaseChildren;

public class RunTestCaseAction extends AnAction {
    protected String displayName;
    private String params;
    private PsiElement targetElement;
    private boolean isByContext = true;

    public RunTestCaseAction(){
        this("", "", null);
    }

    public RunTestCaseAction(String displayName, String params){
        this(displayName, params, null);
    }

    public RunTestCaseAction(String displayName, String params, PsiElement element){
        this.displayName = displayName;
        this.params = params;
        this.targetElement = element;
        isByContext = false;
    }

    protected PsiElement getTargetElement(AnActionEvent e){
        if(isByContext){
            return e.getData(LangDataKeys.PSI_ELEMENT);
        }
        if(this.targetElement == null) {
            return e.getData(LangDataKeys.PSI_ELEMENT);
        }

        return targetElement;
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
    }

    @Override
    public void update(AnActionEvent e) {
        VirtualFile[] files = e.getData(PlatformDataKeys.VIRTUAL_FILE_ARRAY);
        if(files != null && files.length > 1){
            enableAndShowAction(e, "all "+ files.length+" suites", "Run '", displayName);
            return;
        }
        VirtualFile file = e.getData(PlatformDataKeys.VIRTUAL_FILE);
        if (file != null && file.isDirectory()) {
            enableAndShowAction(e, getDisplayName(file.getNameWithoutExtension()), "Run '", displayName);
            return;
        }
        Editor editor = e.getData(PlatformDataKeys.EDITOR);
        PsiElement element = getTargetElement(e);
        if ( editor != null && element!= null ){
            PsiElement parentElement = element.getParent();

            if(parentElement!=null){
                 if (isTagElement(element)) {
                     //show when click to tag
                    enableAndShowAction(e, element.getText(), "Run with tag '", displayName);
                    return;
                } else if(
                        //show when click test case children (Except KeywordDefinition)
//                        parentElement.getText().trim().toLowerCase().startsWith("*** test cases ***")
                        isTestCaseChildren(element)
                ){
                    String testName = StringUtils.isEmpty(getTestCaseName(element))?element.getContainingFile().getName().replace(".robot", ""):getTestCaseName(element);
                    enableAndShowAction(e, getDisplayName(testName), "Run '", displayName);
                    return;
                }else if (element instanceof KeywordDefinitionImpl
                        && ((KeywordDefinitionImpl) element).getKeywordRef() != null
                        && isTestCaseChildren(((KeywordDefinitionImpl) element).getKeywordRef())
                ){
                     //KeywordDefinition belong to Keyword heading -> need get from Keyword ref
                    String testName = getTestCaseName(((KeywordDefinitionImpl) element).getKeywordRef());
                    enableAndShowAction(e, getDisplayName(testName), "Run '", displayName);
                    return;
                }
            }
        }else if (file != null && file.getFileType() instanceof RobotFeatureFileType) {
            enableAndShowAction(e, getDisplayName(file.getNameWithoutExtension()), "Run '", displayName);
            return;
        }
        e.getPresentation().setEnabledAndVisible(false);
    }

    public static void enableAndShowAction(AnActionEvent e, String testName, String action, String label) {
        String prefix = StringUtils.isBlank(label) ? "" : "[" + label + "] ";
        e.getPresentation().setText(prefix + action + testName + "'");
        e.getPresentation().setEnabledAndVisible(true);
        e.getPresentation().setIcon(AllIcons.Actions.Execute);
    }

    /**
     * Determines whether the given element is a tag that can be run on its own.
     * <p>
     * Tags appear either in the {@code [Tags]} bracket setting of a test case or in
     * the suite-level tag settings of the {@code *** Settings ***} section
     * ({@code Test Tags}, {@code Task Tags} and {@code Keyword Tags}).
     *
     * @param element the element the user clicked on.
     * @return true when the element denotes a tag.
     */
    protected static boolean isTagElement(@NotNull PsiElement element) {
        PsiElement parent = element.getParent();
        if (parent == null) {
            return false;
        }
        if (parent.getText().trim().toLowerCase().startsWith("[tags]")) {
            return true;
        }
        // A suite-level tag setting is a Setting whose type is tag-valued; the tag
        // itself is one of its value cells.
        if (parent instanceof Setting) {
            Setting setting = (Setting) parent;
            if (!setting.getType().isTagValued()) {
                return false;
            }
            for (Argument argument : setting.getValue()) {
                if (argument == element) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        Editor editor = e.getData(PlatformDataKeys.EDITOR);
        VirtualFile file = e.getData(PlatformDataKeys.VIRTUAL_FILE);
        VirtualFile[] files = e.getData(PlatformDataKeys.VIRTUAL_FILE_ARRAY);
        PsiElement psiElement = getTargetElement(e);
        if (editor != null && psiElement != null) {
            String suitePath = psiElement.getContainingFile().getVirtualFile().getPath();
            if (isTagElement(psiElement)) {
                // Run by tag inclusion
                String tagName = psiElement.getText();
                RobotRunConfiguration runConfig = getOrCreateConfig(project, "Tag: " + tagName);
                runConfig.suitePath = suitePath;
                runConfig.testName = "";
                runConfig.additionalArgs = "-i \"" + tagName + "\"";
                executeConfig(project, runConfig);
            } else {
                String testName = getTestCaseName(psiElement);
                String configName = StringUtils.isEmpty(testName)
                        ? (file != null ? file.getNameWithoutExtension() : "")
                        : testName;
                executeRunConfig(project, suitePath, testName, configName);
            }
        } else if (file != null && (file.isDirectory() || file.getFileType() instanceof RobotFeatureFileType)) {
            String suitePath;
            String configName;
            if (files != null && files.length > 1) {
                suitePath = Arrays.stream(files).map(VirtualFile::getPath).collect(Collectors.joining("\n"));
                configName = Arrays.stream(files).map(VirtualFile::getNameWithoutExtension).collect(Collectors.joining(" "));
            } else {
                suitePath = file.getPath();
                configName = file.getNameWithoutExtension();
            }
            executeRunConfig(project, suitePath, "", configName);
        }
    }

    protected void executeRunConfig(Project project, String suitePath, String testName, String configName, String scriptName) {
        String displayedName = StringUtils.isBlank(displayName)
                ? configName
                : StringUtils.join("[", displayName, "] ", configName);
        RunManager runManager = RunManager.getInstance(project);
        RunnerAndConfigurationSettings configurationSettings =
                runManager.findConfigurationByTypeAndName(RobotConfigurationType.getInstance().getId(), displayedName);
        RobotRunConfiguration runConfig;
        if (configurationSettings == null) {
            configurationSettings = runManager.createConfiguration(
                    displayedName, RobotConfigurationType.getInstance().getConfigurationFactories()[0]);
            runConfig = (RobotRunConfiguration) configurationSettings.getConfiguration();
        } else {
            runConfig = (RobotRunConfiguration) configurationSettings.getConfiguration();
        }
        runConfig.setName(displayedName);
        runConfig.suitePath = suitePath;
        runConfig.testName = testName;
        // Template-specific extra flags (params field from group actions)
        runConfig.additionalArgs = StringUtils.isBlank(params) ? "" : params;
        runManager.addConfiguration(configurationSettings);
        runManager.setSelectedConfiguration(configurationSettings);

        Executor executor = ExecutorRegistry.getInstance().getExecutorById(DefaultRunExecutor.EXECUTOR_ID);
        ProgramRunner runner = ProgramRunner.getRunner(executor.getId(), runConfig);
        if (runner != null) {
            ExecutionEnvironmentBuilder builder = null;
            try {
                builder = ExecutionEnvironmentBuilder.create(executor, configurationSettings);
            } catch (ExecutionException e) {
                throw new RuntimeException(e);
            }
            ExecutionEnvironment environment = builder.build();
            try {
                runner.execute(environment);
            } catch (ExecutionException e) {
                throw new RuntimeException(e);
            }
        }
    }

    private void executeRunConfig(Project project, String suitePath, String testName, String configName) {
        executeRunConfig(project, suitePath, testName, configName, "robot.run");
    }

    /** Creates or finds a named RobotRunConfiguration and returns it (with displayName prefix applied). */
    protected RobotRunConfiguration getOrCreateConfig(Project project, String configName) {
        String displayedName = StringUtils.isBlank(displayName)
                ? configName
                : StringUtils.join("[", displayName, "] ", configName);
        RunManager runManager = RunManager.getInstance(project);
        RunnerAndConfigurationSettings settings =
                runManager.findConfigurationByTypeAndName(RobotConfigurationType.getInstance().getId(), displayedName);
        if (settings == null) {
            settings = runManager.createConfiguration(
                    displayedName, RobotConfigurationType.getInstance().getConfigurationFactories()[0]);
        }
        RobotRunConfiguration runConfig = (RobotRunConfiguration) settings.getConfiguration();
        runConfig.setName(displayedName);
        runManager.addConfiguration(settings);
        runManager.setSelectedConfiguration(settings);
        return runConfig;
    }

    /** Executes the currently selected run configuration (which must be set via runManager.setSelectedConfiguration). */
    protected void executeConfig(Project project, RobotRunConfiguration runConfig) {
        RunManager runManager = RunManager.getInstance(project);
        RunnerAndConfigurationSettings settings = runManager.getSelectedConfiguration();
        if (settings == null) return;
        Executor executor = ExecutorRegistry.getInstance().getExecutorById(DefaultRunExecutor.EXECUTOR_ID);
        ProgramRunner<?> runner = ProgramRunner.getRunner(executor.getId(), runConfig);
        if (runner != null) {
            try {
                ExecutionEnvironmentBuilder builder = ExecutionEnvironmentBuilder.create(executor, settings);
                runner.execute(builder.build());
            } catch (ExecutionException ex) {
                throw new RuntimeException(ex);
            }
        }
    }

}
