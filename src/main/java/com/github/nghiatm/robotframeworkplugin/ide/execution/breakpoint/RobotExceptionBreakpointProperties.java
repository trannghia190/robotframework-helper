package com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint;

import com.intellij.xdebugger.breakpoints.XBreakpointProperties;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class RobotExceptionBreakpointProperties extends XBreakpointProperties<RobotExceptionBreakpointProperties> {
    @Override
    public @Nullable RobotExceptionBreakpointProperties getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull RobotExceptionBreakpointProperties state) {

    }
}
