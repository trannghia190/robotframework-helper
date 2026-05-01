package com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint;

import com.github.nghiatm.robotframeworkplugin.ide.execution.RoboDebuggerProcess;
import com.intellij.xdebugger.breakpoints.XBreakpointHandler;
import com.intellij.xdebugger.breakpoints.XLineBreakpoint;
import org.jetbrains.annotations.NotNull;

public class RobotLineBreakpointHandler extends XBreakpointHandler<XLineBreakpoint<RobotLineBreakpointProperties>> {

    private final RoboDebuggerProcess debuggerProcess;

    @SuppressWarnings("unchecked")
    public RobotLineBreakpointHandler(@NotNull RoboDebuggerProcess debuggerProcess) {
        super((Class) RobotLineBreakpointType.class);
        this.debuggerProcess = debuggerProcess;
    }

    @Override
    public void registerBreakpoint(@NotNull XLineBreakpoint<RobotLineBreakpointProperties> breakpoint) {
        debuggerProcess.registerBreakpoint(breakpoint);
    }

    @Override
    public void unregisterBreakpoint(@NotNull XLineBreakpoint<RobotLineBreakpointProperties> breakpoint, boolean temporary) {
        debuggerProcess.unregisterBreakpoint(breakpoint);
    }
}
