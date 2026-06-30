package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdFilesExtractor;
import com.intellij.execution.CantRunException;
import com.intellij.execution.DefaultExecutionResult;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.ExecutionResult;
import com.intellij.execution.Executor;
import com.intellij.execution.configurations.CommandLineState;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.filters.TextConsoleBuilder;
import com.intellij.execution.filters.TextConsoleBuilderFactory;
import com.intellij.execution.filters.UrlFilter;
import com.intellij.execution.process.KillableColoredProcessHandler;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessTerminatedListener;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.Key;
import com.intellij.util.io.BaseOutputReader;
import com.jetbrains.python.sdk.PythonSdkUtil;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class RobotRunProfileState extends CommandLineState implements ProcessListener {

    public static final int DEBUGGER_DEFAULT_PORT = 6612;
    public static final Key<Integer> DEBUG_PORT = Key.create("ROBOT_DEBUG_PORT");
    public static final String TESTFRAMEWORK_NAME = "RobotHelper";

    private final RobotRunConfiguration config;
    private final ExecutionEnvironment environment;
    /** Set by RobotDebugProgramRunner before startProcess() when in debug mode. */
    private int debugPort = -1;
    /** Set by RobotDebugProgramRunner when the Python (pydevd) channel is enabled. */
    private int pydevdPort = -1;

    public RobotRunProfileState(RobotRunConfiguration config, ExecutionEnvironment environment) {
        super(environment);
        this.config = config;
        this.environment = environment;
    }

    public void setDebugPort(int port) {
        this.debugPort = port;
    }

    public void setPydevdPort(int port) {
        this.pydevdPort = port;
    }

    // ── process building ──────────────────────────────────────────────────────

    @Override
    public ProcessHandler startProcess() throws ExecutionException {
        GeneralCommandLine commandLine = buildCommandLine();
        // Override readerOptions() to tell IntelliJ this is a mostly-silent process
        // (it will be idle for long periods while paused at breakpoints). Without this
        // IntelliJ logs a spurious warning about "no output for a long time".
        KillableColoredProcessHandler handler = new KillableColoredProcessHandler(commandLine) {
            @Override
            protected @NotNull BaseOutputReader.Options readerOptions() {
                return BaseOutputReader.Options.forMostlySilentProcess();
            }
        };
        handler.putUserData(DEBUG_PORT, debugPort > 0 ? debugPort : -1);
        ProcessTerminatedListener.attach(handler);
        handler.addProcessListener(this);
        return handler;
    }

    private GeneralCommandLine buildCommandLine() throws CantRunException {
        Project project = environment.getProject();
        Sdk sdk = getRobotPythonSdk(project);
        if (sdk == null) throw new CantRunException("No Python SDK configured for this project.");

        RobotOptionsProvider options = RobotOptionsProvider.getInstance();
        RobotWslPathMapper pathMapper = RobotWslPathMapper.create(project, sdk);
        String pythonExe = pathMapper.toRuntimePath(sdk.getHomePath());

        // If Python (pydevd) debug is enabled, extract the pydevd files from
        // the bundled JetBrains Python plugin. If the plugin is not installed
        // we silently skip — the user will get pure RF keyword-level debug.
        @Nullable Path pydevdDir = (pydevdPort > 0) ? PydevdFilesExtractor.extract() : null;

        List<String> cmd = new ArrayList<>();
        cmd.add(pythonExe);

        String module = (config.scriptModule != null && !config.scriptModule.isEmpty())
                ? config.scriptModule : "robot.run";

        if (pydevdDir != null && pydevdPort > 0) {
            // Wrap as: python <pydevdDir>/rf_pydevd_wrapper.py <pyPort> -m robot.run ...
            // The wrapper attaches the bundled pydevd_pycharm debugger and then
            // re-execs the rest of the command via runpy.run_module. This avoids
            // the pydevd CLI's "--file" limitation (which can only take one
            // single file path and would otherwise drop the --listener and all
            // the robot options).
            cmd.add(pathMapper.toRuntimePath(pydevdDir.resolve("rf_pydevd_wrapper.py").toString()));
            cmd.add(Integer.toString(pydevdPort));
            cmd.add("-m");
            cmd.add(module);
        } else {
            cmd.add("-m");
            cmd.add(module);
        }

        if (debugPort > 0) {
            // Inject the bundled listener for debug mode
            String listenerPath = extractDebugListener();
            cmd.add("--listener");
            cmd.add(pathMapper.toRuntimePath(listenerPath) + ":" + debugPort);
        }

        // color output
        cmd.add("-C");
        cmd.add("ansi");

        // output dir
        String outputDir = options.getOutputDir();
        if (StringUtils.isNotBlank(outputDir)) {
            cmd.add("--outputdir");
            cmd.add(pathMapper.toRuntimePath(outputDir));
        }

        // python paths
        String pythonPathStr = options.getPythonPath();
        if (StringUtils.isNotBlank(pythonPathStr)) {
            for (String p : pythonPathStr.split(";")) {
                if (StringUtils.isNotBlank(p)) {
                    cmd.add("--pythonpath");
                    cmd.add(pathMapper.toRuntimePath(p.trim()));
                }
            }
        }

        // variables from options
        for (Map.Entry<String, String> entry : options.getExecVariables().entrySet()) {
            cmd.add("--variable");
            cmd.add(entry.getKey() + ":" + entry.getValue());
        }

        // active template params (first template, if any)
        Map<String, String> templates = options.getExecParamsTemplate();
        if (!templates.isEmpty()) {
            String templateArgs = templates.values().iterator().next();
            if (StringUtils.isNotBlank(templateArgs)) {
                // split by space but keep quoted strings together
                for (String part : templateArgs.trim().split("\\s+")) {
                    cmd.add(part);
                }
            }
        }

        // test name filter
        String testName = config.testName;
        if (StringUtils.isNotBlank(testName)) {
            cmd.add("--test");
            cmd.add(testName);
        }

        // additional args from run configuration editor
        String additionalArgs = config.additionalArgs;
        if (StringUtils.isNotBlank(additionalArgs)) {
            for (String part : additionalArgs.trim().split("\\s+")) {
                cmd.add(part);
            }
        }

        // suite path(s) — must be last; newline-delimited for multiple paths
        String suitePath = config.suitePath;
        if (StringUtils.isBlank(suitePath)) {
            throw new CantRunException("No test suite path configured. Please edit the run configuration.");
        }
        for (String path : suitePath.split("\n")) {
            if (StringUtils.isNotBlank(path)) cmd.add(pathMapper.toRuntimePath(path.trim()));
        }

        GeneralCommandLine commandLine = new GeneralCommandLine(cmd);
        // use project base dir as working dir so relative paths work
        String basePath = project.getBasePath();
        if (basePath != null) commandLine.setWorkDirectory(pathMapper.toRuntimePath(basePath));

        // If we extracted pydevd files, prepend their path to PYTHONPATH so
        // `import pydevd` (and friends) resolves inside the robot process.
        if (pydevdDir != null) {
            Map<String, String> env = commandLine.getEnvironment();
            String current = env.get("PYTHONPATH");
            String separator = pathMapper.isEnabled() ? ":" : java.io.File.pathSeparator;
            String pydevdPath = pathMapper.toRuntimePath(pydevdDir.toString());
            env.put("PYTHONPATH", pydevdPath + (current != null ? separator + current : ""));
            env.put("PYDEV_DEBUG", "True");
        }

        return commandLine;
    }

    // ── console ───────────────────────────────────────────────────────────────

    @Override
    public ExecutionResult execute(Executor executor, ProgramRunner<?> runner) throws ExecutionException {
        ProcessHandler processHandler = startProcess();
        ConsoleView consoleView = createAndAttachConsole(processHandler);
        return new DefaultExecutionResult(consoleView, processHandler, createActions(consoleView, processHandler));
    }

    private ConsoleView createAndAttachConsole(ProcessHandler processHandler) {
        TextConsoleBuilder builder = TextConsoleBuilderFactory.getInstance()
                .createBuilder(environment.getProject());
        builder.addFilter(new UrlFilter());
        builder.addFilter(new RobotLocalFileHyperlinkFilter(environment.getProject()));
        builder.addFilter(new RobotReportHyperlinkFilter(environment.getProject()));
        ConsoleView consoleView = builder.getConsole();
        consoleView.attachToProcess(processHandler);
        return consoleView;
    }

    // ── SDK helper ────────────────────────────────────────────────────────────

    public static @Nullable Sdk getRobotPythonSdk(Project project) {
        Sdk sdk = ProjectRootManager.getInstance(project).getProjectSdk();
        if (sdk != null && PythonSdkUtil.isPythonSdk(sdk)) return sdk;
        for (Module module : ModuleManager.getInstance(project).getModules()) {
            sdk = PythonSdkUtil.findPythonSdk(module);
            if (sdk != null) return sdk;
        }
        return null;
    }

    // ── debug listener extraction ─────────────────────────────────────────────

    /**
     * Extracts the bundled rf_debugger_listener.py to a temp file and returns its path.
     * The file is reused across runs (overwritten each time to pick up plugin updates).
     */
    private static String extractDebugListener() throws CantRunException {
        String tmpDir = System.getProperty("java.io.tmpdir");
        java.io.File outFile = new java.io.File(tmpDir, "rf_debugger_listener.py");
        try (java.io.InputStream in = RobotRunProfileState.class.getResourceAsStream(
                "/debugger/rf_debugger_listener.py")) {
            if (in == null) {
                throw new CantRunException("Bundled debug listener not found in plugin resources.");
            }
            java.nio.file.Files.copy(in, outFile.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException e) {
            throw new CantRunException("Failed to extract debug listener: " + e.getMessage());
        }
        return outFile.getAbsolutePath();
    }

    // ── ProcessListener ───────────────────────────────────────────────────────

    @Override
    public void startNotified(@NotNull ProcessEvent event) {}

    @Override
    public void processTerminated(@NotNull ProcessEvent event) {}
}