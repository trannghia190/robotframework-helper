package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.google.gson.Gson;
import com.intellij.xdebugger.XExpression;
import com.intellij.xdebugger.frame.XNamedValue;
import com.intellij.xdebugger.frame.XValueModifier;
import com.intellij.xdebugger.frame.XValueNode;
import com.intellij.xdebugger.frame.XValuePlace;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Represents one Robot Framework variable in the debugger Variables panel.
 * Supports in-place editing via SET_VAR protocol.
 */
public class RobotXValue extends XNamedValue {

    private RobotVariable variable;
    private final RobotDebugServer server;
    private static final Gson GSON = new Gson();

    public RobotXValue(@NotNull RobotVariable variable, @NotNull RobotDebugServer server) {
        super(variable.name);
        this.variable = variable;
        this.server   = server;
    }

    @Override
    public void computePresentation(@NotNull XValueNode node, @NotNull XValuePlace place) {
        node.setPresentation(null, variable.type, variable.value, false);
    }

    @Override
    public @Nullable XValueModifier getModifier() {
        return new XValueModifier() {
            @Override
            public void setValue(@NotNull XExpression expression, @NotNull XModificationCallback callback) {
                applyValue(expression.getExpression(), callback);
            }

            @Override
            public void setValue(@NotNull String expression, @NotNull XModificationCallback callback) {
                applyValue(expression, callback);
            }

            private void applyValue(@NotNull String expression, @NotNull XModificationCallback callback) {
                variable = new RobotVariable(variable.name, expression, variable.type);
                Map<String, String> payload = Map.of("name", variable.name, "value", expression);
                server.sendSetVar(GSON.toJson(payload));
                callback.valueModified();
            }

            @Override
            public @Nullable String getInitialValueEditorText() {
                return variable.value;
            }
        };
    }
}
