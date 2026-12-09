package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.ide.execution.debugpy.PydevdFilesExtractor;
import com.github.nghiatm.robotframeworkplugin.psi.util.RobotUtil;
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
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil;
import com.intellij.execution.testframework.sm.runner.SMRunnerConsolePropertiesProvider;
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties;
import com.intellij.execution.testframework.ui.BaseTestsOutputConsoleView;
import com.intellij.execution.process.KillableColoredProcessHandler;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessTerminatedListener;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.Key;
import com.intellij.psi.PsiFile;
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

        // WSLDistribution.patchCommandLine (and the subsequent createProcess)
        // assert that they run on a background thread. startProcess() may be
        // invoked on the EDT by the IDE's run flow, so we hop to a pooled
        // thread before invoking GeneralCommandLine.createProcess().
        Process process;
        try {
            process = ApplicationManager.getApplication().executeOnPooledThread(() -> {
                try {
                    return commandLine.createProcess();
                } catch (ExecutionException e) {
                    throw new RuntimeException(e);
                }
            }).get();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new ExecutionException("Interrupted while starting the robot process.", ie);
        } catch (java.util.concurrent.ExecutionException ee) {
            Throwable cause = ee.getCause();
            if (cause instanceof RuntimeException && cause.getCause() instanceof ExecutionException) {
                throw (ExecutionException) cause.getCause();
            }
            if (cause instanceof ExecutionException) {
                throw (ExecutionException) cause;
            }
            throw new ExecutionException("Failed to start the robot process: " + cause.getMessage(), cause);
        }

        // Use KillableColoredProcessHandler so the output reader runs ANSI escape
        // decoding (the bare OSProcessHandler would forward raw "\033[32m"
//        sequences to the console). The (Process, String, Charset) constructor
        // is required because we already have a started Process — we don't
        // pass a GeneralCommandLine, which would re-trigger createProcess()
        // and trip the EDT assert inside patchCommandLine.
        KillableColoredProcessHandler handler = new KillableColoredProcessHandler(
                process, commandLine.getCommandLineString(), commandLine.getCharset()) {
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
            cmd.add(toWslOrRuntimePath(pathMapper, pydevdDir.resolve("rf_pydevd_wrapper.py").toString()));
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
            cmd.add(toWslOrRuntimePath(pathMapper, listenerPath) + ":" + debugPort);
        } else if (pydevdPort <= 0 && "robot.run".equals(module)) {
            // Structured test-runner output: report progress as TeamCity service
            // messages so the Run tool window shows a suite/test tree. This is
            // only wired for plain `robot.run` (pabot fans out to child
            // processes and would interleave the messages) and not in debug
            // mode (the debugger has its own console and protocol).
            String testListenerPath = extractTestListener();
            cmd.add("--listener");
            cmd.add(toWslOrRuntimePath(pathMapper, testListenerPath));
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

        // custom suite name declared by the `Name` setting. When the suite renames
        // itself, the path alone no longer identifies it, so the name is passed
        // explicitly with --suite.
        String suiteName = resolveSuiteName(project);
        if (StringUtils.isNotBlank(suiteName)) {
            cmd.add("--suite");
            cmd.add(suiteName);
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


        // Set the workdir only for non-WSL projects. For WSL/remote SDKs
        // the host-side basePath does not exist on the local host; the
        // JetBrains platform sets the remote working directory on the
        // WSL side via WSLCommandLineOptions inside patchCommandLine.
        String basePath = project.getBasePath();
        if (basePath != null && !pathMapper.isEnabled()) {
            commandLine.setWorkDirectory(basePath);
        }

        // If we extracted pydevd files, prepend their path to PYTHONPATH so
        // `import pydevd` (and friends) resolves inside the robot process.
        if (pydevdDir != null) {
            Map<String, String> env = commandLine.getEnvironment();
            String current = env.get("PYTHONPATH");
            env.put("PYTHONPATH", toWslOrRuntimePath(pathMapper, pydevdDir.toString())
                    + (current != null ? java.io.File.pathSeparator + current : ""));
            env.put("PYDEV_DEBUG", "True");
        }

        // Delegate WSL handling (workdir, executable path, env, argv path
        // translation) to the JetBrains platform via patchCommandLine. This
        // mirrors how the Python plugin launches WSL interpreters and
        // removes the need for hand-rolled path rewriting in this class.
        if (pathMapper.isEnabled()) {
            pathMapper.patch(commandLine, project, basePath);
        }

        return commandLine;
    }

    /**
     * Resolves the custom suite name declared by the {@code Name} setting of the
     * suite that is about to run.
     * <p>
     * The name is read from the file at run time rather than cached in the run
     * configuration, so renaming the suite takes effect immediately without
     * recreating the configuration. When the file cannot be read, the name stored
     * in the configuration is used as a fallback.
     *
     * @param project the project the suite belongs to.
     * @return the suite name, or an empty string when the suite does not declare one.
     */
    @NotNull
    private String resolveSuiteName(@NotNull Project project) {
        // --suite is a Robot Framework option. Pabot has its own command line
        // handling and rejects options it does not know, so the flag is only
        // emitted for the plain robot runner.
        String module = (config.scriptModule != null && !config.scriptModule.isEmpty())
                ? config.scriptModule : "robot.run";
        if (!"robot.run".equals(module)) {
            return "";
        }
        String suitePath = config.suitePath;
        if (StringUtils.isBlank(suitePath)) {
            return StringUtils.defaultString(config.suiteName);
        }
        // --suite selects a single suite, so it only makes sense when exactly one
        // suite is executed. With several paths the flag would filter across all
        // of them and could silently drop the other suites' tests.
        if (suitePath.contains("\n")) {
            return "";
        }
        try {
            String declared = ReadAction.compute(() -> {
                PsiFile psiFile = RobotUtil.findSuiteFile(project, suitePath.trim());
                return RobotUtil.getSuiteName(psiFile);
            });
            if (StringUtils.isNotBlank(declared)) {
                return declared;
            }
        } catch (Exception e) {
            // Fall through to the value stored in the configuration.
        }
        return StringUtils.defaultString(config.suiteName);
    }

    // ── console ───────────────────────────────────────────────────────────────

    @Override
    public ExecutionResult execute(Executor executor, ProgramRunner<?> runner) throws ExecutionException {
        ProcessHandler processHandler = startProcess();
        ConsoleView consoleView = createAndAttachConsole(processHandler, executor);
        return new DefaultExecutionResult(consoleView, processHandler, createActions(consoleView, processHandler));
    }

    /**
     * Builds the SM (service-message) test console so the Run tool window shows
     * a suite/test tree on the left and the plain robot output on the right.
     * The bundled rf_test_runner_listener.py emits TeamCity service messages
     * that the platform's OutputToGeneralTestEventsConverter turns into nodes.
     *
     * <p>The extra hyperlink filters (local files, reports) are still attached
     * to the underlying console view.
     */
    private ConsoleView createAndAttachConsole(ProcessHandler processHandler, Executor executor) throws ExecutionException {
        Project project = environment.getProject();

        BaseTestsOutputConsoleView consoleView;
        if (config instanceof SMRunnerConsolePropertiesProvider) {
            SMTRunnerConsoleProperties properties =
                    ((SMRunnerConsolePropertiesProvider) config).createTestConsoleProperties(executor);
            consoleView = SMTestRunnerConnectionUtil.createAndAttachConsole(
                    TESTFRAMEWORK_NAME, processHandler, properties);
        } else {
            // Fallback: plain text console (e.g. unusual config subclasses).
            TextConsoleBuilder builder = TextConsoleBuilderFactory.getInstance().createBuilder(project);
            builder.addFilter(new UrlFilter());
            builder.addFilter(new RobotLocalFileHyperlinkFilter(project));
            builder.addFilter(new RobotReportHyperlinkFilter(project));
            ConsoleView textConsole = builder.getConsole();
            textConsole.attachToProcess(processHandler);
            return textConsole;
        }

        consoleView.addMessageFilter(new UrlFilter());
        consoleView.addMessageFilter(new RobotLocalFileHyperlinkFilter(project));
        consoleView.addMessageFilter(new RobotReportHyperlinkFilter(project));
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

    /**
     * Extracts the bundled rf_test_runner_listener.py (which emits TeamCity
     * service messages for the structured test tree) to a temp file and returns
     * its path. The file is rewritten each run so plugin updates are picked up.
     */
    private static String extractTestListener() throws CantRunException {
        String tmpDir = System.getProperty("java.io.tmpdir");
        java.io.File outFile = new java.io.File(tmpDir, "rf_test_runner_listener.py");
        try (java.io.InputStream in = RobotRunProfileState.class.getResourceAsStream(
                "/debugger/rf_test_runner_listener.py")) {
            if (in == null) {
                throw new CantRunException("Bundled test runner listener not found in plugin resources.");
            }
            java.nio.file.Files.copy(in, outFile.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException e) {
            throw new CantRunException("Failed to extract test runner listener: " + e.getMessage());
        }
        return outFile.getAbsolutePath();
    }

    // ── ProcessListener ───────────────────────────────────────────────────────

    @Override
    public void startNotified(@NotNull ProcessEvent event) {}

    @Override
    public void processTerminated(@NotNull ProcessEvent event) {}

    /**
     * Resolves a host-side path to a WSL-accessible path when the SDK runs
     * inside WSL: Windows drive paths ({@code C:\...}) are translated to
     * their {@code /mnt/c/...} interop equivalent (which is reachable from
     * the Linux process), and other paths are passed through
     * {@link RobotWslPathMapper#toRuntimePath} so UNC forms are translated
     * to Linux paths. When WSL is not active the input is returned as-is.
     */
    private static String toWslOrRuntimePath(@NotNull RobotWslPathMapper mapper, @NotNull String hostPath) {
        if (!mapper.isEnabled()) {
            return hostPath;
        }
        String interop = mapper.toWslInteropPath(hostPath);
        if (interop != null) {
            return interop;
        }
        return mapper.toRuntimePath(hostPath);
    }
}