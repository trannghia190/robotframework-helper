package com.github.nghiatm.robotframeworkplugin.psi.element;

import com.intellij.psi.PsiNamedElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;

/**
 * @author Stephen Abrams
 */
public interface KeywordDefinition extends RobotStatement, PsiNamedElement {

    @NotNull
    List<KeywordInvokable> getInvokedKeywords();

    /**
     * This does not include variables that are saved globally as a result of calling this keyword.
     *
     * @return a list of variables as defined in the arguments of this keyword
     */
    @NotNull
    Collection<DefinedVariable> getDeclaredVariables();

    /**
     * Determines if this keyword definition has inline variables defined within its name.
     *
     * @return true if there are inline variables defined, false otherwise.
     */
    boolean hasInlineVariables();

    /**
     * The documentation of this keyword, i.e. the value of its {@code [Documentation]}
     * setting. The value may span several rows, in which case the rows are joined
     * with a line separator.
     *
     * @return the documentation of this keyword, or {@code null} when it has none.
     */
    @Nullable
    String getDocumentation();

    /**
     * The arguments of this keyword, i.e. the value cells of its {@code [Arguments]}
     * setting, with their default values left intact (e.g. {@code ${password}=secret}).
     *
     * @return the arguments of this keyword, empty when it takes none.
     */
    @NotNull
    List<String> getArgumentsTexts();

    /**
     * The tags of this keyword, i.e. the value cells of its {@code [Tags]} setting.
     *
     * @return the tags of this keyword, empty when it has none.
     */
    @NotNull
    List<String> getTags();

    /**
     * The timeout of this keyword, i.e. the value of its {@code [Timeout]} setting.
     *
     * @return the timeout of this keyword, or {@code null} when it has none.
     */
    @Nullable
    String getTimeout();

    /**
     * The value of this keyword's {@code [Return]} setting.
     *
     * @return the returned value, or {@code null} when the keyword returns nothing.
     */
    @Nullable
    String getReturnValue();

    /**
     * The keyword invoked by this keyword's {@code [Setup]} setting.
     *
     * @return the setup keyword, or {@code null} when the keyword has no setup.
     */
    @Nullable
    String getSetup();

    /**
     * The keyword invoked by this keyword's {@code [Teardown]} setting.
     *
     * @return the teardown keyword, or {@code null} when the keyword has no teardown.
     */
    @Nullable
    String getTeardown();
}
