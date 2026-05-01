package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.configurations.RunnerSettings;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.runners.AsyncProgramRunner;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.ui.RunContentDescriptor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.concurrency.Promise;

import static com.intellij.execution.runners.DefaultProgramRunnerKt.showRunContent;
import static org.jetbrains.concurrency.Promises.resolvedPromise;

public class RobotProgramRunner extends AsyncProgramRunner<RunnerSettings> {
    @Override
    protected @NotNull Promise<RunContentDescriptor> execute(@NotNull ExecutionEnvironment executionEnvironment, @NotNull RunProfileState runProfileState) throws ExecutionException {
        FileDocumentManager.getInstance().saveAllDocuments();
        return resolvedPromise(doExecute((RobotRunProfileState) runProfileState, executionEnvironment));
    }

    @Override
    public @NotNull @NonNls String getRunnerId() {
        return "robotframework-runner";
    }

    private RunContentDescriptor doExecute(RobotRunProfileState state, ExecutionEnvironment environment) throws ExecutionException {
        return showRunContent(state.execute(environment.getExecutor(), this), environment);
    }

    @Override
    public boolean canRun(@NotNull String executorId, @NotNull RunProfile profile) {
        return (executorId == DefaultRunExecutor.EXECUTOR_ID) && profile instanceof RobotRunConfiguration;
    }
}
