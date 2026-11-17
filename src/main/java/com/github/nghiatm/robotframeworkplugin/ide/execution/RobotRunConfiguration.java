package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.github.nghiatm.robotframeworkplugin.ide.modal.RobotTestItem;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.LocatableConfigurationBase;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.testframework.sm.runner.SMRunnerConsolePropertiesProvider;
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.InvalidDataException;
import com.intellij.openapi.util.WriteExternalException;
import org.jdom.Element;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public class RobotRunConfiguration extends LocatableConfigurationBase<ConfigurationFactory> implements SMRunnerConsolePropertiesProvider {

    public List<RobotTestItem> includedTestItems = new ArrayList<>();
    public List<String> paths = new ArrayList<>();

    /** Absolute path to the .robot file or directory to run. */
    public String suitePath = "";
    /** Test name/pattern (e.g. "My Test" or "*smoke*"). Empty means run whole suite. */
    public String testName = "";
    /** Additional robot CLI arguments, appended verbatim to the command. */
    public String additionalArgs = "";
    /** Python module to run (default: robot.run; can be overridden to pabot.pabot etc.). */
    public String scriptModule = "robot.run";
    /**
     * Custom suite name declared by the {@code Name} setting of the suite. When set,
     * the run is restricted to this suite via {@code --suite}. Empty means the suite
     * is selected by path only.
     */
    public String suiteName = "";

    protected RobotRunConfiguration(@NotNull Project project, @NotNull ConfigurationFactory factory) {
        super(project, factory, "Robot Framework");
    }

    @Override
    public @NotNull SettingsEditor<? extends RunConfiguration> getConfigurationEditor() {
        return new RobotRunConfigurationEditor();
    }

    @Override
    public @Nullable RunProfileState getState(@NotNull Executor executor, @NotNull ExecutionEnvironment environment) throws ExecutionException {
        return new RobotRunProfileState(this, environment);
    }

    @Override
    public SMTRunnerConsoleProperties createTestConsoleProperties(Executor executor) {
        return new RobotRunnerConsoleProperties(this, "Robot Framework", executor);
    }

    @Override
    public void readExternal(@NotNull Element element) throws InvalidDataException {
        super.readExternal(element);
        suitePath = element.getAttributeValue("suitePath", "");
        testName = element.getAttributeValue("testName", "");
        additionalArgs = element.getAttributeValue("additionalArgs", "");
        scriptModule = element.getAttributeValue("scriptModule", "robot.run");
        suiteName = element.getAttributeValue("suiteName", "");
    }

    @Override
    public void writeExternal(@NotNull Element element) throws WriteExternalException {
        super.writeExternal(element);
        element.setAttribute("suitePath", suitePath != null ? suitePath : "");
        element.setAttribute("testName", testName != null ? testName : "");
        element.setAttribute("additionalArgs", additionalArgs != null ? additionalArgs : "");
        element.setAttribute("scriptModule", scriptModule != null ? scriptModule : "robot.run");
        element.setAttribute("suiteName", suiteName != null ? suiteName : "");
    }
}
