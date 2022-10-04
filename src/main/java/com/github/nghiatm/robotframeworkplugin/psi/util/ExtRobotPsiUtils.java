package com.github.nghiatm.robotframeworkplugin.psi.util;

import com.github.nghiatm.robotframeworkplugin.psi.RobotFeatureFileType;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.element.RobotFileImpl;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableImpl;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFileFactory;
import com.intellij.psi.util.PsiTreeUtil;

public class ExtRobotPsiUtils {
    private PsiElement psiElement;


    public ExtRobotPsiUtils(PsiElement element){
        this.psiElement = element;
    }

    public PsiElement getPsiElement() {
        return psiElement;
    }

    public VariableImpl createVariable(String name){
        RobotFileImpl dummyFile = createFileFromText(
                "*** Keywords ***\n" +
                        "Setup initial data\n" +
                        "    "+name);
        return PsiTreeUtil.findChildOfType(dummyFile.getNode().getPsi(), VariableImpl.class);
    }

    public KeywordInvokable createKeyword(String name){
        RobotFileImpl dummyFile = createFileFromText(
                "*** Keywords ***\n" +
                        "KeyDef\n" +
                        "   "+name
                );
        return PsiTreeUtil.findChildOfType(dummyFile.getNode().getPsi(), KeywordInvokable.class);
    }

    private RobotFileImpl createFileFromText(String content){
        return (RobotFileImpl) PsiFileFactory.getInstance(psiElement.getProject())
                .createFileFromText("dummy", RobotFeatureFileType.getInstance(), content.trim());
    }
}
