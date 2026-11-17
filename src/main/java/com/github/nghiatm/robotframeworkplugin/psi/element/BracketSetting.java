package com.github.nghiatm.robotframeworkplugin.psi.element;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * @author mrubino
 */
public interface BracketSetting extends RobotStatement {
    /**
     * Determines if the current element is an '[Arguments]' element.
     *
     * @return true if this is an argument element; false otherwise.
     */
    boolean isArguments();
    /**
     * Determines if the current element is a '[Teardown]' element.
     *
     * @return true if this is a teardown element; false otherwise.
     */
    boolean isTeardown();
    /**
     * Determines if the current element is a '[Return]' element.
     *
     * @return true if this is a return element; false otherwise.
     */
    boolean isReturn();
    /**
     * Determines if the current element is a '[Documentation]' element.
     *
     * @return true if this is a documentation element; false otherwise.
     */
    boolean isDocumentation();
    /**
     * Determines if the current element is a '[Tags]' element.
     *
     * @return true if this is a tags element; false otherwise.
     */
    boolean isTags();
    /**
     * Determines if the current element is a '[Timeout]' element.
     *
     * @return true if this is a timeout element; false otherwise.
     */
    boolean isTimeout();
    /**
     * Determines if the current element is a '[Setup]' element.
     *
     * @return true if this is a setup element; false otherwise.
     */
    boolean isSetup();
    /**
     * The value cells of this setting, i.e. everything after the setting name.
     * For {@code [Documentation]    Some text} this is {@code [Some text]}.
     *
     * @return the value cells of this setting, empty when it declares no value.
     */
    @NotNull
    List<String> getValues();
}
