package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.configurations.RunnerSettings;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.process.ProcessHandler;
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

        // Pre-bind a ServerSocket for the Python (pydevd) channel so the
        // subprocess can connect to a known port from the very first byte.
        // We don't accept() here — RoboDebuggerProcess will hand the socket
        // to PydevdClient which accepts on its own thread.
        int pydevdPort = -1;
        final java.net.ServerSocket[] pydevdSockHolder = new java.net.ServerSocket[1];
        try {
            pydevdSockHolder[0] = new java.net.ServerSocket(0, 0, java.net.InetAddress.getByName("127.0.0.1"));
            pydevdPort = pydevdSockHolder[0].getLocalPort();
            server.setPydevdPort(pydevdPort);
        } catch (Exception e) {
            pydevdPort = -1;  // Python debug disabled; fall back to plain flow
        }
        final java.net.ServerSocket pydevdSock = pydevdSockHolder[0];
        final int finalPydevdPort = pydevdPort;

        // Tell the run profile to inject the listener at the chosen port
        robotState.setDebugPort(port);
        robotState.setPydevdPort(finalPydevdPort);

        // Start the robot process now (the server socket is already bound at OS level,
        // so the listener can connect even before Java calls accept()).
        // startNotify() is intentionally NOT called here — it is called inside
        // RoboDebuggerProcess.createConsole() AFTER the console is attached to the
        // process handler, so no stdout output events are lost.
        ProcessHandler processHandler = robotState.startProcess();

        XDebugSession session = XDebuggerManager.getInstance(environment.getProject())
                .startSession(environment, new XDebugProcessStarter() {
                    @Override
                    public @NotNull XDebugProcess start(@NotNull XDebugSession xDebugSession) throws ExecutionException {
                        // Wire the real process handler into the debug process so the
                        // session can track termination and show console output.
                        return new RoboDebuggerProcess(xDebugSession, server, processHandler, pydevdSock);
                    }
                });

        return resolvedPromise(session.getRunContentDescriptor());
    }
}
