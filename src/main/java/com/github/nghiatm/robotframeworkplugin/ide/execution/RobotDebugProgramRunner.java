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

        // Create the debug server first so we know the port
        RobotDebugServer server;
        try {
            server = new RobotDebugServer();
        } catch (Exception e) {
            throw new ExecutionException("Cannot open debug server socket: " + e.getMessage(), e);
        }
        int port = server.getPort();

        // Tell the run profile to inject the listener at the chosen port
        robotState.setDebugPort(port);

        XDebugSession session = XDebuggerManager.getInstance(environment.getProject())
                .startSession(environment, new XDebugProcessStarter() {
                    @Override
                    public @NotNull XDebugProcess start(@NotNull XDebugSession xDebugSession) throws ExecutionException {
                        // Start the robot process (with --listener injected)
                        robotState.startProcess();
                        // Create the debug process — it starts the handshake in background
                        return new RoboDebuggerProcess(xDebugSession, server);
                    }
                });

        return resolvedPromise(session.getRunContentDescriptor());
    }
}
