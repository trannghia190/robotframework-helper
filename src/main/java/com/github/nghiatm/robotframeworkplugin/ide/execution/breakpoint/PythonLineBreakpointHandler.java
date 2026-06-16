package com.github.nghiatm.robotframeworkplugin.ide.execution.breakpoint;

import com.github.nghiatm.robotframeworkplugin.ide.execution.RoboDebuggerProcess;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.breakpoints.XBreakpointHandler;
import com.intellij.xdebugger.breakpoints.XLineBreakpoint;
import org.jetbrains.annotations.NotNull;

/**
 * Forwards Python (.py) gutter breakpoints to the
 * {@link RoboDebuggerProcess}, which pushes them to the pydevd channel.
 */
public class PythonLineBreakpointHandler extends XBreakpointHandler<XLineBreakpoint<RobotLineBreakpointProperties>> {

    private static final Logger LOG = Logger.getInstance(PythonLineBreakpointHandler.class);
    private final RoboDebuggerProcess debuggerProcess;

    @SuppressWarnings("unchecked")
    public PythonLineBreakpointHandler(@NotNull RoboDebuggerProcess debuggerProcess) {
        super((Class) PythonLineBreakpointType.class);
        this.debuggerProcess = debuggerProcess;
    }

    @Override
    public void registerBreakpoint(@NotNull XLineBreakpoint<RobotLineBreakpointProperties> breakpoint) {
        XSourcePosition pos = breakpoint.getSourcePosition();
        if (pos == null) {
            LOG.warn("PythonLineBreakpointHandler: registerBreakpoint called but pos is null");
            return;
        }
        VirtualFile vf = pos.getFile();
        if (vf == null) {
            LOG.warn("PythonLineBreakpointHandler: registerBreakpoint called but vf is null");
            return;
        }
        LOG.info("PythonLineBreakpointHandler: registerBreakpoint file=" + vf.getPath() + " line=" + (pos.getLine() + 1));
        debuggerProcess.installPyBreakpoint(vf.getPath(), pos.getLine());
    }

    @Override
    public void unregisterBreakpoint(@NotNull XLineBreakpoint<RobotLineBreakpointProperties> breakpoint, boolean temporary) {
        XSourcePosition pos = breakpoint.getSourcePosition();
        if (pos == null) return;
        VirtualFile vf = pos.getFile();
        if (vf == null) return;
        LOG.info("PythonLineBreakpointHandler: unregisterBreakpoint file=" + vf.getPath() + " line=" + (pos.getLine() + 1));
        debuggerProcess.clearPyBreakpoint(vf.getPath(), pos.getLine());
    }
}
