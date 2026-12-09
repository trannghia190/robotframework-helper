package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.Executor;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.testframework.sm.runner.SMTestLocator;
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.NlsSafe;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class RobotRunnerConsoleProperties extends SMTRunnerConsoleProperties {

    RobotRunProfileState state = null;

    public RobotRunnerConsoleProperties(@NotNull RunConfiguration config, @NlsSafe @NotNull String testFrameworkName, @NotNull Executor executor) {
        super(config, testFrameworkName, executor);
    }

    public RobotRunnerConsoleProperties(@NotNull Project project, @NotNull RunProfile config, @NlsSafe @NotNull String testFrameworkName, @NotNull Executor executor) {
        super(project, config, testFrameworkName, executor);
    }

    @Override
    public @Nullable SMTestLocator getTestLocator() {
        return new RobotTestLocator();
    }

    public void setState(RobotRunProfileState state) {
        this.state = state;
    }
}
