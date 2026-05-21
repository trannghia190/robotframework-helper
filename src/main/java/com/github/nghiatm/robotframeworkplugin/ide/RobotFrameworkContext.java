package com.github.nghiatm.robotframeworkplugin.ide;

import com.github.nghiatm.robotframeworkplugin.psi.RobotFeatureFileType;
import com.intellij.codeInsight.template.FileTypeBasedContextType;

public class RobotFrameworkContext extends FileTypeBasedContextType {
    public RobotFrameworkContext() {
        super("RobotFrameworkTemplate", "Robot Framework", RobotFeatureFileType.getInstance());
    }
}
