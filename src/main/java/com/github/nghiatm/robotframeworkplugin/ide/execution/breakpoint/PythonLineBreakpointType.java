package com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.xdebugger.breakpoints.XLineBreakpointType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Line breakpoint for Python source files. The hybrid Robot + Python
 * debugger routes these to {@link com.github.nghiatm.robotframeworkplugin.ide.execution.RoboDebuggerProcess#installPyBreakpoint}
 * which in turn pushes them through the pydevd (JetBrains) channel.
 */
public class PythonLineBreakpointType extends XLineBreakpointType<RobotLineBreakpointProperties> {
    public PythonLineBreakpointType() {
        super("PythonLineBreakpointType", "Python Line Breakpoint");
    }

    @Override
    public @Nullable RobotLineBreakpointProperties createBreakpointProperties(@NotNull VirtualFile file, int line) {
        return new RobotLineBreakpointProperties();
    }

    @Override
    public boolean canPutAt(@NotNull VirtualFile file, int line, @NotNull Project project) {
        return "py".equalsIgnoreCase(file.getExtension());
    }

    /**
     * Higher priority so the IDE prefers our type over the bundled Python
     * plugin's line breakpoint for .py files (otherwise the Python plugin
     * "steals" the gutter click and our handler is never called).
     */
    @Override
    public int getPriority() {
        return 200;
    }

    @Override
    public boolean isSuspendThreadSupported() {
        return true;
    }
}
