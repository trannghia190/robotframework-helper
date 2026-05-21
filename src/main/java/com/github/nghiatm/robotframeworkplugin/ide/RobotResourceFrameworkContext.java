package com.github.nghiatm.robotframeworkplugin.ide;

import com.github.nghiatm.robotframeworkplugin.psi.RobotResourceFileType;
import com.intellij.codeInsight.template.FileTypeBasedContextType;

public class RobotResourceFrameworkContext extends FileTypeBasedContextType {
    public RobotResourceFrameworkContext() {
        super("RobotResourceFrameworkTemplate", "Robot Resource Framework", RobotResourceFileType.getInstance());
    }
}
