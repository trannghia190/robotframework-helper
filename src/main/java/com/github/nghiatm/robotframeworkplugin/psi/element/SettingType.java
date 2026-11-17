package com.github.nghiatm.robotframeworkplugin.psi.element;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.TreeMap;

/**
 * The kind of a setting declared in the {@code *** Settings ***} section.
 * <p>
 * Robot Framework accepts setting names case-insensitively and treats a few
 * spellings as aliases of each other, so the lookup table below is keyed with
 * {@link String#CASE_INSENSITIVE_ORDER} and registers every accepted alias.
 *
 * @author nghia
 */
public enum SettingType {

    /** Custom suite name; overrides the name derived from the file or directory name (RF 6.1+). */
    NAME,
    /** Suite documentation. */
    DOCUMENTATION,
    /** Free suite metadata as name-value pairs. */
    METADATA,
    /** Keyword executed before any tests or child suites. */
    SUITE_SETUP,
    /** Keyword executed before the suite; alias of {@link #SUITE_SETUP}. */
    SUITE_PRECONDITION,
    /** Keyword executed after all tests and child suites have completed. */
    SUITE_TEARDOWN,
    /** Keyword executed after the suite; alias of {@link #SUITE_TEARDOWN}. */
    SUITE_POSTCONDITION,
    /** Default setup keyword for all tests in the suite. */
    TEST_SETUP,
    /** Default setup keyword for all tasks in the suite; alias of {@link #TEST_SETUP}. */
    TASK_SETUP,
    /** Default teardown keyword for all tests in the suite. */
    TEST_TEARDOWN,
    /** Default teardown keyword for all tasks in the suite; alias of {@link #TEST_TEARDOWN}. */
    TASK_TEARDOWN,
    /** Default template keyword for all tests in the suite. */
    TEST_TEMPLATE,
    /** Default template keyword for all tasks in the suite; alias of {@link #TEST_TEMPLATE}. */
    TASK_TEMPLATE,
    /** Default timeout for all tests in the suite. */
    TEST_TIMEOUT,
    /** Default timeout for all tasks in the suite; alias of {@link #TEST_TIMEOUT}. */
    TASK_TIMEOUT,
    /** Tags applied to all tests in the suite. */
    TEST_TAGS,
    /** Tags applied to all tasks in the suite; alias of {@link #TEST_TAGS}. */
    TASK_TAGS,
    /** Tags applied to all keywords in the local {@code *** Keywords ***} section. */
    KEYWORD_TAGS,
    /** Deprecated in RF 6.0 in favour of {@link #TEST_TAGS}; still honored by the framework. */
    FORCE_TAGS,
    /** Deprecated in RF 6.0 in favour of {@link #TEST_TAGS}; still honored by the framework. */
    DEFAULT_TAGS,
    /** Unrecognized setting. */
    UNKNOWN;

    private static final Map<String, SettingType> MAP = new TreeMap<String, SettingType>(String.CASE_INSENSITIVE_ORDER);

    static {
        MAP.put("name", NAME);
        MAP.put("documentation", DOCUMENTATION);
        MAP.put("metadata", METADATA);
        MAP.put("suite setup", SUITE_SETUP);
        MAP.put("suite precondition", SUITE_PRECONDITION);
        MAP.put("suite teardown", SUITE_TEARDOWN);
        MAP.put("suite postcondition", SUITE_POSTCONDITION);
        // "Suite Post Condition" is the spelling used by older Robot Framework
        // releases and by the plugin's own keyword table.
        MAP.put("suite post condition", SUITE_POSTCONDITION);
        MAP.put("test setup", TEST_SETUP);
        MAP.put("task setup", TASK_SETUP);
        MAP.put("test teardown", TEST_TEARDOWN);
        MAP.put("task teardown", TASK_TEARDOWN);
        MAP.put("test template", TEST_TEMPLATE);
        MAP.put("task template", TASK_TEMPLATE);
        MAP.put("test timeout", TEST_TIMEOUT);
        MAP.put("task timeout", TASK_TIMEOUT);
        MAP.put("test tags", TEST_TAGS);
        MAP.put("task tags", TASK_TAGS);
        MAP.put("keyword tags", KEYWORD_TAGS);
        MAP.put("force tags", FORCE_TAGS);
        MAP.put("default tags", DEFAULT_TAGS);
    }

    /**
     * Determines the type of a setting from its name.
     *
     * @param text the setting name as written in the file.
     * @return the matching type, or {@link #UNKNOWN} when the name is not a
     *         recognized setting.
     */
    @NotNull
    public static SettingType getType(@Nullable String text) {
        if (text == null) {
            return UNKNOWN;
        }
        SettingType result = MAP.get(text.trim());
        return result == null ? UNKNOWN : result;
    }

    /**
     * @return true when the value of this setting is a keyword name that should
     *         be resolved against the suite's keywords (e.g. {@code Suite Setup}).
     */
    public boolean isKeywordValued() {
        switch (this) {
            case SUITE_SETUP:
            case SUITE_PRECONDITION:
            case SUITE_TEARDOWN:
            case SUITE_POSTCONDITION:
            case TEST_SETUP:
            case TASK_SETUP:
            case TEST_TEARDOWN:
            case TASK_TEARDOWN:
            case TEST_TEMPLATE:
            case TASK_TEMPLATE:
                return true;
            default:
                return false;
        }
    }

    /**
     * @return true when the value of this setting is a list of tags.
     */
    public boolean isTagValued() {
        switch (this) {
            case TEST_TAGS:
            case TASK_TAGS:
            case KEYWORD_TAGS:
            case FORCE_TAGS:
            case DEFAULT_TAGS:
                return true;
            default:
                return false;
        }
    }

    /**
     * @return true when this setting carries free-form text (e.g. {@code Documentation}).
     */
    public boolean isTextValued() {
        switch (this) {
            case NAME:
            case DOCUMENTATION:
            case METADATA:
            case TEST_TIMEOUT:
            case TASK_TIMEOUT:
                return true;
            default:
                return false;
        }
    }
}
