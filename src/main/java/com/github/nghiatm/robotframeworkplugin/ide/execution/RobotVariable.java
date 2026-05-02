package com.github.nghiatm.robotframeworkplugin.ide.execution;

/** A Robot Framework variable snapshot (name, value, type) sent from the debug listener. */
public class RobotVariable {
    public final String name;
    public final String value;
    public final String type;

    public RobotVariable(String name, String value, String type) {
        this.name  = name  != null ? name  : "";
        this.value = value != null ? value : "";
        this.type  = type  != null ? type  : "str";
    }
}
