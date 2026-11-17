package com.github.nghiatm.robotframeworkplugin.psi.element;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * A single setting declared in the {@code *** Settings ***} section, e.g.
 * {@code Suite Setup    Open Browser}.
 *
 * @author mrubino
 */
public interface Setting extends RobotStatement {

    /**
     * @return the kind of this setting, never {@code null}.
     */
    @NotNull
    SettingType getType();

    /**
     * @return the setting name exactly as written in the file.
     */
    @NotNull
    String getName();

    /**
     * The value cells of this setting, i.e. everything after the setting name.
     * For a keyword-valued setting such as {@code Suite Setup    Open Browser}
     * this is empty, because the keyword is modelled as a sibling
     * {@link KeywordStatement} rather than as a plain argument.
     *
     * @return the value cells of this setting.
     */
    @NotNull
    List<Argument> getValue();

    /**
     * @return the value cells rendered as plain text.
     */
    @NotNull
    List<String> getValueTexts();

    /**
     * The custom suite name declared by a {@code Name} setting.
     *
     * @return the suite name, or {@code null} when this setting is not a
     *         {@code Name} setting or declares no value.
     */
    @Nullable
    String getSuiteName();

    /**
     * The tags declared by this setting, e.g. {@code Test Tags    smoke    fast}
     * yields {@code [smoke, fast]}. A leading {@code -} marks a tag removal and is
     * stripped, matching Robot Framework's own handling.
     *
     * @return the tags of this setting, empty when this setting declares none.
     */
    @NotNull
    List<String> getTags();

    /**
     * The metadata declared by this setting. Robot Framework defines the first
     * value cell as the metadata name and the remaining cells as its value, so
     * {@code Metadata    name    Value} yields {@code {name=Value}}.
     *
     * @return the metadata of this setting, empty when this setting declares none.
     */
    @NotNull
    Map<String, String> getMetadata();

    /**
     * Determines if the current element is a 'Suite Teardown' element.
     *
     * @return true if this is a suite teardown element; false otherwise.
     */
    boolean isSuiteTeardown();

    /**
     * Determines if the current element is a 'Test Teardown' element.
     *
     * @return true if this is a test teardown element; false otherwise.
     */
    boolean isTestTeardown();
}
