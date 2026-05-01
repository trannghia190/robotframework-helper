package com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint;

import com.intellij.xdebugger.breakpoints.XBreakpoint;
import com.intellij.xdebugger.breakpoints.XBreakpointType;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class RobotExceptionBreakpointType extends XBreakpointType<XBreakpoint<RobotExceptionBreakpointProperties>, RobotExceptionBreakpointProperties> {
    public RobotExceptionBreakpointType() {
        super("robot-exception-breakpoint", "Robot Framework Exception Breakpoint");
    }


    @Override
    public @Nls String getDisplayText(XBreakpoint breakpoint) {
        return "Exception Breakpoint";
    }

    @Override
    public @Nullable RobotExceptionBreakpointProperties createProperties() {
        return new RobotExceptionBreakpointProperties();
    }

    @Override
    public @Nullable XBreakpoint<RobotExceptionBreakpointProperties> createDefaultBreakpoint(@NotNull XBreakpointCreator<RobotExceptionBreakpointProperties> creator) {
        XBreakpoint<RobotExceptionBreakpointProperties> breakpoint = creator.createBreakpoint(new RobotExceptionBreakpointProperties());
        breakpoint.setEnabled(true);
        return breakpoint;
    }
}
