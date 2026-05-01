package com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint;

import com.intellij.xdebugger.breakpoints.XBreakpointProperties;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class RobotLineBreakpointProperties extends XBreakpointProperties<RobotLineBreakpointProperties> {
    @Override
    public @Nullable RobotLineBreakpointProperties getState() {
        return this;
    }

    @Override
    public void loadState(@NotNull RobotLineBreakpointProperties state) {

    }
}
