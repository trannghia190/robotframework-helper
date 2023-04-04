package com.github.nghiatm.robotframeworkplugin.ide.action;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinitionImpl;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.LangDataKeys;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import org.apache.commons.lang.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

import static com.github.nghiatm.robotframeworkplugin.ide.execution.RobotRunnerConfigurationProducer.getTestCaseName;
import static com.github.nghiatm.robotframeworkplugin.psi.util.RobotUtil.isTestCaseChildren;

public class RunActionGroup extends ActionGroup {
    @Override
    public AnAction @NotNull [] getChildren(@Nullable AnActionEvent e) {
        Project project = e.getProject();
        Map<String, String> templates = RobotOptionsProvider.getInstance(project).getExecParamsTemplate();
        AnAction[] anActions = new AnAction[templates.size()];
        int index = 0;
        for(Map.Entry<String, String> entry: templates.entrySet()){
            String name = entry.getKey();
            String value = entry.getValue();
            AnAction anAction = new RunTestCaseAction(name, value);
            anActions[index] = anAction;
            index++;
        }
        return anActions;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        Map<String, String> templates = RobotOptionsProvider.getInstance(project).getExecParamsTemplate();
        if (templates.size()<2){
            e.getPresentation().setEnabledAndVisible(false);
            return;
        }
        Editor editor = e.getData(PlatformDataKeys.EDITOR);
        PsiElement element = e.getData(LangDataKeys.PSI_ELEMENT);
        if ( editor != null && element!= null ){
            PsiElement parentElement = element.getParent();
            if(parentElement!=null){
                if (parentElement.getText().trim().toLowerCase().startsWith("[tags]") ){
                    e.getPresentation().setText("Run with tag '" + element.getText() + "'");
                    e.getPresentation().setEnabledAndVisible(true);
                    return;
                } else if(
                        isTestCaseChildren(element)
                ){
                    String testName = StringUtils.isEmpty(getTestCaseName(element))?element.getContainingFile().getName().replace(".robot", ""):getTestCaseName(element);
                    if(testName.length() > 18){
                        testName = testName.substring(0, 18) + " ...";
                    }
                    e.getPresentation().setText("Run '" + testName + "' ...");
                    e.getPresentation().setEnabledAndVisible(true);
                    return;
                }else if (element instanceof KeywordDefinitionImpl
                        && ((KeywordDefinitionImpl) element).getKeywordRef() != null
                        && isTestCaseChildren(((KeywordDefinitionImpl) element).getKeywordRef())
                ){
                    String testName = getTestCaseName(((KeywordDefinitionImpl) element).getKeywordRef());
                    if(testName.length() > 18){
                        testName = testName.substring(0, 18) + " ...";
                    }
                    e.getPresentation().setText("Run '" + testName + "' ...");
                    e.getPresentation().setEnabledAndVisible(true);
                    return;
                }
            }
        }
        e.getPresentation().setEnabledAndVisible(false);
    }

    @Override
    public boolean isPopup() {
        return true;
    }
}
