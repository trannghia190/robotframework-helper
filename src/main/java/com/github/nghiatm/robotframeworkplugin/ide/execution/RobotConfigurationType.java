package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.github.nghiatm.robotframeworkplugin.ide.icons.RobotIcons;
import com.intellij.execution.configurations.ConfigurationTypeBase;
import com.intellij.execution.configurations.ConfigurationTypeUtil;

public class RobotConfigurationType extends ConfigurationTypeBase {
    private final RobotRunConfigurationFactory configurationFactory;

    public RobotConfigurationType() {
        super("RobotConfigurationType", "Robot Framework", "Robot Framework run configuration", RobotIcons.RUN_CONFIG);
        configurationFactory = new RobotRunConfigurationFactory(this);
        addFactory(configurationFactory);
    }

    public static RobotConfigurationType getInstance() {
        return ConfigurationTypeUtil.findConfigurationType(RobotConfigurationType.class);
    }

    public RobotRunConfigurationFactory getConfigurationFactory() {
        return configurationFactory;
    }

}
