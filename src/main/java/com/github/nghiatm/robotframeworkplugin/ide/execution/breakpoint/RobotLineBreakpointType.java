package com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.xdebugger.breakpoints.XLineBreakpointType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class RobotLineBreakpointType extends XLineBreakpointType<RobotLineBreakpointProperties> {
    protected RobotLineBreakpointType() {
        super("RobotLineBreakpointType", "Robot Framework Line Breakpoint");
    }

    @Override
    public @Nullable RobotLineBreakpointProperties createBreakpointProperties(@NotNull VirtualFile file, int line) {
        return new RobotLineBreakpointProperties();
    }

    @Override
    public boolean canPutAt(@NotNull VirtualFile file, int line, @NotNull Project project) {
        String ext = file.getExtension();
        return "robot".equalsIgnoreCase(ext) || "resource".equalsIgnoreCase(ext);
    }
}
