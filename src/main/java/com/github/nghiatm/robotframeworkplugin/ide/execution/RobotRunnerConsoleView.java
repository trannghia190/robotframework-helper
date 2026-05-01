package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.testframework.TestConsoleProperties;
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView;
import org.jetbrains.annotations.Nullable;

public class RobotRunnerConsoleView extends SMTRunnerConsoleView {

    public RobotRunnerConsoleView(TestConsoleProperties consoleProperties) {
        super(consoleProperties);
    }

    public RobotRunnerConsoleView(TestConsoleProperties consoleProperties, @Nullable String splitterProperty) {
        super(consoleProperties, splitterProperty);
    }
}
