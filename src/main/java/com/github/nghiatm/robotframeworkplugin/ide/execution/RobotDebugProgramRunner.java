package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.configurations.RunnerSettings;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.runners.AsyncProgramRunner;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.ui.RunContentDescriptor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugProcessStarter;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebuggerManager;
import com.github.nghiatm.robotframeworkplugin.psi.util.NetUtil;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.concurrency.Promise;

import static org.jetbrains.concurrency.Promises.resolvedPromise;

public class RobotDebugProgramRunner extends AsyncProgramRunner<RunnerSettings> {

    public static final @NonNls String ID = "robotframework-debug-runner";

    @Override
    public @NotNull @NonNls String getRunnerId() {
        return ID;
    }

    @Override
    public boolean canRun(@NotNull String executorId, @NotNull RunProfile profile) {
        return DefaultDebugExecutor.EXECUTOR_ID.equals(executorId) && profile instanceof RobotRunConfiguration;
    }

    @Override
    protected @NotNull Promise<RunContentDescriptor> execute(
            @NotNull ExecutionEnvironment environment,
            @NotNull RunProfileState state) throws ExecutionException {

        FileDocumentManager.getInstance().saveAllDocuments();

        RobotRunProfileState robotState = (RobotRunProfileState) state;
        int port = NetUtil.findFreePort(RobotRunProfileState.DEBUGGER_DEFAULT_PORT, null);

        // Start the robotcode debug process (robot test runner with DAP listener)
        robotState.setDebugPort(port);
        robotState.startProcess(); // starts the process in background

        XDebugSession session = XDebuggerManager.getInstance(environment.getProject())
                .startSession(environment, new XDebugProcessStarter() {
                    @Override
                    public @NotNull XDebugProcess start(@NotNull XDebugSession xDebugSession) {
                        return new RoboDebuggerProcess(xDebugSession, port);
                    }
                });

        return resolvedPromise(session.getRunContentDescriptor());
    }
}
