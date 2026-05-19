package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.github.nghiatm.robotframeworkplugin.ide.icons.RobotIcons;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.ConfigurationType;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;

public class RobotRunConfigurationFactory extends ConfigurationFactory {

    public RobotRunConfigurationFactory(@NotNull ConfigurationType type) {
        super(type);
    }

    @Override
    public @NotNull RunConfiguration createTemplateConfiguration(@NotNull Project project) {
        return new RobotRunConfiguration(project, this);
    }

    @Override
    public @NotNull String getId() {
        return "RobotRunConfigurationFactory";
    }

    @Override
    public Icon getIcon() {
        return RobotIcons.RUN_CONFIG;
    }
}
