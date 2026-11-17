package com.github.nghiatm.robotframeworkplugin.ide.documentation;

import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinition;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinitionImpl;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.intellij.lang.documentation.DocumentationProvider;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * Shows a documentation popup for Robot Framework user keywords, i.e. keywords
 * defined in a {@code *** Keywords ***} section.
 * <p>
 * The popup shows the keyword name, its arguments, the documentation declared with
 * {@code [Documentation]} and any other bracket settings of the keyword, in the
 * same spirit as the Python plugin shows the signature and docstring of a Python
 * function.
 * <p>
 * Keywords imported from Python libraries are not handled here: the Python plugin
 * already shows their signature and docstring.
 *
 * @author nghia
 */
public class RobotDocumentationProvider implements DocumentationProvider {

    @Nullable
    @Override
    public String getQuickNavigateInfo(@Nullable PsiElement element, @Nullable PsiElement originalElement) {
        KeywordDefinition definition = findKeywordDefinition(element, originalElement);
        if (definition == null) {
            return null;
        }
        return buildSignature(definition);
    }

    @Nullable
    @Override
    public String generateDoc(@Nullable PsiElement element, @Nullable PsiElement originalElement) {
        KeywordDefinition definition = findKeywordDefinition(element, originalElement);
        if (definition == null) {
            return null;
        }
        return buildDocumentation(definition);
    }

    /**
     * Finds the keyword definition the given element belongs to.
     *
     * @param element the element the documentation was requested for.
     * @param originalElement the element the cursor was on.
     * @return the keyword definition, or {@code null} when the element does not
     *         belong to one.
     */
    @Nullable
    private static KeywordDefinition findKeywordDefinition(@Nullable PsiElement element,
                                                            @Nullable PsiElement originalElement) {
        for (PsiElement candidate : new PsiElement[]{element, originalElement}) {
            if (candidate == null) {
                continue;
            }
            // The cursor may be on the name of the keyword definition itself.
            KeywordDefinition definition = asKeywordDefinition(candidate);
            if (definition != null) {
                return definition;
            }
            // Or on a keyword call that resolves to the definition.
            definition = resolveKeywordDefinition(candidate);
            if (definition != null) {
                return definition;
            }
        }
        // Finally, the cursor may be somewhere inside a definition, e.g. on its
        // documentation. A keyword call that does not resolve is not part of a
        // definition in any meaningful sense, so it is not considered here.
        for (PsiElement candidate : new PsiElement[]{element, originalElement}) {
            if (candidate == null || asKeywordInvokable(candidate) != null) {
                continue;
            }
            KeywordDefinition enclosing = PsiTreeUtil.getParentOfType(candidate, KeywordDefinition.class);
            if (enclosing != null) {
                return enclosing;
            }
        }
        return null;
    }

    /**
     * Resolves a keyword call to the keyword definition it refers to.
     *
     * @param element the element the documentation was requested for.
     * @return the resolved keyword definition, or {@code null} when the element is
     *         not a keyword call or does not resolve to a Robot keyword.
     */
    @Nullable
    private static KeywordDefinition resolveKeywordDefinition(@NotNull PsiElement element) {
        KeywordInvokable invokable = asKeywordInvokable(element);
        if (invokable == null) {
            return null;
        }
        PsiReference reference = invokable.getReference();
        if (reference == null) {
            return null;
        }
        PsiElement resolved = reference.resolve();
        return asKeywordDefinition(resolved);
    }

    @Nullable
    private static KeywordInvokable asKeywordInvokable(@Nullable PsiElement element) {
        if (element instanceof KeywordInvokable) {
            return (KeywordInvokable) element;
        }
        return PsiTreeUtil.getParentOfType(element, KeywordInvokable.class);
    }

    @Nullable
    private static KeywordDefinition asKeywordDefinition(@Nullable PsiElement element) {
        if (element instanceof KeywordDefinitionImpl) {
            return (KeywordDefinitionImpl) element;
        }
        return null;
    }

    /**
     * Builds the one line signature of the keyword, e.g.
     * {@code Login To Application(${user}, ${password}=secret)}.
     *
     * @param definition the keyword definition.
     * @return the signature of the keyword.
     */
    @NotNull
    private static String buildSignature(@NotNull KeywordDefinition definition) {
        String name = definition.getName();
        if (name == null) {
            name = "";
        }
        List<String> arguments = definition.getArgumentsTexts();
        if (arguments.isEmpty()) {
            return name;
        }
        return name + "(" + String.join(", ", arguments) + ")";
    }

    /**
     * Builds the HTML documentation of the keyword.
     *
     * @param definition the keyword definition.
     * @return the HTML documentation, or {@code null} when the keyword has nothing
     *         to show beyond its name.
     */
    @Nullable
    private static String buildDocumentation(@NotNull KeywordDefinition definition) {
        StringBuilder html = new StringBuilder();
        String name = definition.getName();
        if (name == null) {
            name = "";
        }
        html.append("<div class='definition'><pre>")
                .append(StringUtil.escapeXmlEntities(name))
                .append("</pre></div>");

        List<String> arguments = definition.getArgumentsTexts();
        if (!arguments.isEmpty()) {
            html.append("<div class='content'><pre>")
                    .append(StringUtil.escapeXmlEntities(String.join("  ", arguments)))
                    .append("</pre></div>");
        }

        String documentation = definition.getDocumentation();
        if (documentation != null && !documentation.trim().isEmpty()) {
            html.append("<div class='content'>")
                    .append(StringUtil.escapeXmlEntities(documentation))
                    .append("</div>");
        }

        appendSetting(html, "Tags", definition.getTags());
        appendSetting(html, "Timeout", single(definition.getTimeout()));
        appendSetting(html, "Setup", single(definition.getSetup()));
        appendSetting(html, "Teardown", single(definition.getTeardown()));
        appendSetting(html, "Returns", single(definition.getReturnValue()));

        return html.toString();
    }

    private static void appendSetting(@NotNull StringBuilder html, @NotNull String label,
                                      @Nullable List<String> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        html.append("<div class='content'><p><b>").append(label).append(":</b> ")
                .append(StringUtil.escapeXmlEntities(String.join(", ", values)))
                .append("</p></div>");
    }

    private static void appendSetting(@NotNull StringBuilder html, @NotNull String label,
                                      @Nullable String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        appendSetting(html, label, Collections.singletonList(value));
    }

    @Nullable
    private static List<String> single(@Nullable String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return Collections.singletonList(value);
    }
}
