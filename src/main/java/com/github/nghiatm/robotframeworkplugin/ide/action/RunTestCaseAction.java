package com.github.nghiatm.robotframeworkplugin.ide.action;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinitionImpl;
import com.github.nghiatm.robotframeworkplugin.psi.util.LogUtil;
import com.intellij.execution.Executor;
import com.intellij.execution.ExecutorRegistry;
import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.RunnerRegistry;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.execution.ui.RunContentDescriptor;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.LangDataKeys;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.psi.PsiElement;
import com.jetbrains.python.run.PythonConfigurationType;
import com.jetbrains.python.run.PythonRunConfiguration;
import org.apache.commons.lang.StringUtils;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.awt.*;
import java.util.Map;

import static com.github.nghiatm.robotframeworkplugin.ide.execution.RobotRunnerConfigurationProducer.getKeywordNameFromAnyElement;
import static com.github.nghiatm.robotframeworkplugin.ide.execution.RobotRunnerConfigurationProducer.getTestCaseName;
import static com.github.nghiatm.robotframeworkplugin.psi.util.RobotUtil.isTestCaseChildren;

public class RunTestCaseAction extends AnAction {
    private String displayName;
    private String params;
    private PsiElement targetElement;
    private static final int displayLength = 18;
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

    private PsiElement getTargetElement(AnActionEvent e){
        if(isByContext){
            return e.getData(LangDataKeys.PSI_ELEMENT);
        }
        if(this.targetElement == null) {
            return e.getData(LangDataKeys.PSI_ELEMENT);
        }

        return targetElement;
    }

    @Override
    public void update(AnActionEvent e) {
        Editor editor = e.getData(PlatformDataKeys.EDITOR);
        PsiElement element = getTargetElement(e);
        if ( editor != null && element!= null ){
            PsiElement parentElement = element.getParent();

            if(parentElement!=null){
                 if (parentElement.getText().trim().toLowerCase().startsWith("[tags]") ){
                     //show when click to tag
                    enableAndShowAction(e, element.getText(), "Run with tag '");
                    return;
                } else if(
                        //show when click test case children (Except KeywordDefinition)
//                        parentElement.getText().trim().toLowerCase().startsWith("*** test cases ***")
                        isTestCaseChildren(element)
                ){
                    String testName = StringUtils.isEmpty(getTestCaseName(element))?element.getContainingFile().getName().replace(".robot", ""):getTestCaseName(element);
                    if(testName.length() > displayLength){
                        testName = testName.substring(0, displayLength) + " ...";
                    }
                    enableAndShowAction(e, testName, "Run '");
                    return;
                }else if (element instanceof KeywordDefinitionImpl
                        && ((KeywordDefinitionImpl) element).getKeywordRef() != null
                        && isTestCaseChildren(((KeywordDefinitionImpl) element).getKeywordRef())
                ){
                     //KeywordDefinition belong to Keyword heading -> need get from Keyword ref
                    String testName = getTestCaseName(((KeywordDefinitionImpl) element).getKeywordRef());
                    if(testName.length() > displayLength){
                        testName = testName.substring(0, displayLength) + " ...";
                    }
                    enableAndShowAction(e, testName, "Run '");
                    return;
                }
            }
        }
        e.getPresentation().setEnabledAndVisible(false);
    }

    private void enableAndShowAction(AnActionEvent e, String testName, String s) {
        String prefix = StringUtils.isBlank(displayName) ? "" : "[" + displayName + "] ";
        e.getPresentation().setText(prefix + s + testName + "'");
        e.getPresentation().setEnabledAndVisible(true);
        e.getPresentation().setIcon(AllIcons.Actions.Execute);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Editor editor = e.getData(PlatformDataKeys.EDITOR);
        if (editor != null) {
            PsiElement psiElement = getTargetElement(e);
            if (psiElement != null) {
                // Do something with the selected element
                Project project = e.getProject();
                if (project != null) {
                    RunManager runManager = RunManager.getInstance(project);
                    RunnerAndConfigurationSettings configurationSettings = runManager.createConfiguration("test", PythonConfigurationType.getInstance().getConfigurationFactories()[0]);
                    try {
                        PythonRunConfiguration runConfig = (PythonRunConfiguration) configurationSettings.getConfiguration();
                        runConfig.setUseModuleSdk(false);
                        runConfig.setModuleMode(true);
                        runConfig.setScriptName("robot.run");
                        runConfig.setWorkingDirectory(project.getBasePath());
                        runConfig.setScriptParameters(getRunParameters(project, psiElement, editor));
                        Sdk sdk = ProjectRootManager.getInstance(project).getProjectSdk();
                        if (sdk != null) {
                            runConfig.setSdkHome(sdk.getHomePath());
                        }
                        runConfig.setName(psiElement.getText());

                        // Get the runner and execute the configuration
                        Executor executor = ExecutorRegistry.getInstance().getExecutorById(DefaultRunExecutor.EXECUTOR_ID);
                        ExecutionEnvironmentBuilder environmentBuilder = ExecutionEnvironmentBuilder.create(executor, runConfig);
                        ProgramRunner runner = RunnerRegistry.getInstance().getRunner(executor.getId(), runConfig);
                        runner.execute(environmentBuilder.build(), new ProgramRunner.Callback() {
                            @Override
                            public void processStarted(RunContentDescriptor descriptor) {
                                ConsoleView consoleView = (ConsoleView) descriptor.getExecutionConsole();
                                JComponent consoleComponent = consoleView.getComponent();
                                DefaultActionGroup actionGroup = new DefaultActionGroup();
                                actionGroup.add(new ShowResultAction());
                                ActionToolbar actionToolbar = ActionManager.getInstance().createActionToolbar("MyToolbar", actionGroup, true);
                                consoleComponent.add(actionToolbar.getComponent(), BorderLayout.PAGE_START);
                                consoleComponent.revalidate();
                                consoleComponent.repaint();

                            }
                        });
                    } catch (Exception ex) {
                        ex.printStackTrace();
                    }
                }
            }
        }

    }

    private String getRunParameters(Project project, PsiElement psiElement, Editor editor){
        String result = "";


        PsiElement parentElement = psiElement.getParent();
        String sourcePath = psiElement.getContainingFile().getVirtualFile().getCanonicalPath();

        if(parentElement != null){
            //add output dir
            String outputDir = RobotOptionsProvider.getInstance(project).getOutputDir();
            if(StringUtils.isNotBlank(outputDir)){
                result += " --outputdir "+ outputDir;
            }

            //add parameters
            if(StringUtils.isBlank(params)){
                //if not call from group action -> get first template to run
                Map<String, String> templates = RobotOptionsProvider.getInstance(project).getExecParamsTemplate();
                if (templates.size() >= 1){
                    Map.Entry<String,String> entry = templates.entrySet().iterator().next();
                    String value = entry.getValue();
                    result += " " + value;
                }
            }else{
                //use the chosen template to run
                result += " " + params;
            }

            //add variables
            Map<String, String> variables = RobotOptionsProvider.getInstance(project).getExecVariables();
            for(Map.Entry<String, String> entry : variables.entrySet()){
                result += " --variable " + entry.getKey() +":"+entry.getValue();
            }

            if( parentElement.getText().trim().toLowerCase().startsWith("[tags]")){
                result += " -i \"" + psiElement.getText() + "\" " + sourcePath;
            }else if (isTestCaseChildren(psiElement)){
                String testName = StringUtils.isEmpty(getTestCaseName(psiElement))?"*":getTestCaseName(psiElement);
                result += " -t \"" + testName + "\" " + sourcePath;
            }else if (psiElement instanceof KeywordDefinitionImpl
                    && ((KeywordDefinitionImpl) psiElement).getKeywordRef() != null
                    && isTestCaseChildren(((KeywordDefinitionImpl) psiElement).getKeywordRef())
            ){
                String testName = getKeywordNameFromAnyElement (((KeywordDefinitionImpl) psiElement).getKeywordRef());
                LogUtil.debug("test name: " + testName, null, null, project);
                result += " -t \"" + testName + "\" " + sourcePath;
            }else{
                result += " -t \"" + "*" + "\" " + sourcePath;
            }
        }

        return result;
    }
}
