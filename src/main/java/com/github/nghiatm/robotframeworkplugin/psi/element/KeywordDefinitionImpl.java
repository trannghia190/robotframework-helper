package com.github.nghiatm.robotframeworkplugin.psi.element;

import com.github.nghiatm.robotframeworkplugin.ide.icons.RobotIcons;
import com.github.nghiatm.robotframeworkplugin.psi.util.ExtRobotPsiUtils;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceCollector;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceEntity;
import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiNameIdentifierOwner;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author Stephen Abrams
 */
public class KeywordDefinitionImpl extends RobotPsiElementBase implements KeywordDefinition, DefinedKeyword, PerformanceEntity, PsiNameIdentifierOwner {

    private static final Pattern PATTERN = Pattern.compile("(.*?)(\\$\\{.*?\\})(.*)");
    private static final String ANY = ".*?";
    private static final String DOT = ".";

    private Pattern pattern;
    private List<KeywordInvokable> invokedKeywords;
    private Collection<DefinedVariable> definedInlineVariables;
    private Collection<DefinedVariable> definedArguments;
    private String namespace;
    private Pattern namespacePattern;
    private Boolean embedded;
    private boolean isTestCase;

    private PsiElement keywordRef;

    public KeywordDefinitionImpl(@NotNull final ASTNode node) {
        super(node);
    }

    public PsiElement getKeywordRef(){
        return keywordRef;
    }

    public void setKeywordRef(PsiElement element){
        this.keywordRef = element;
    }

    public boolean isTestCase() {
        return isTestCase;
    }

    public void setIsTestCase(boolean testCase) {
        isTestCase = testCase;
    }

    @NotNull
    @Override
    public List<KeywordInvokable> getInvokedKeywords() {
        List<KeywordInvokable> results = this.invokedKeywords;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "invoked keywords");
            results = collectInvokedKeywords();
            this.invokedKeywords = results;
            debug.complete();
        }
        return results;
    }

    private List<KeywordInvokable> collectInvokedKeywords() {
        List<KeywordInvokable> results = new ArrayList<KeywordInvokable>();
        for (PsiElement statement : getChildren()) {
            if (statement instanceof KeywordStatement || statement instanceof BracketSetting) {
                //noinspection unchecked
                results.addAll(PsiTreeUtil.collectElementsOfType(statement, KeywordInvokable.class));
            }
        }
        return results;
    }

    @NotNull
    @Override
    public Collection<DefinedVariable> getDeclaredVariables() {
        Collection<DefinedVariable> results = new LinkedHashSet<DefinedVariable>();
        results.addAll(getArguments());
        results.addAll(getInlineVariables());
        return results;
    }

    @Override
    public boolean hasInlineVariables() {
        return getInlineVariables().size() > 0;
    }

    @NotNull
    private Collection<DefinedVariable> getInlineVariables() {
        Collection<DefinedVariable> results = this.definedInlineVariables;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "inline variables");
            results = collectInlineVariables();
            this.definedInlineVariables = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private Collection<DefinedVariable> collectInlineVariables() {
        Collection<DefinedVariable> results = new LinkedHashSet<DefinedVariable>();
        for (PsiElement child : getChildren()) {
            if (child instanceof KeywordDefinitionId) {
                for (PsiElement grandChild : child.getChildren()) {
                    if (grandChild instanceof DefinedVariable) {
                        results.add((DefinedVariable) grandChild);
                    }
                }
            }
        }
        return results;
    }

    @NotNull
    private Collection<DefinedVariable> getArguments() {
        Collection<DefinedVariable> results = this.definedArguments;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "arguments");
            results = determineArguments();
            this.definedArguments = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private Collection<DefinedVariable> determineArguments() {
        Collection<DefinedVariable> results = new LinkedHashSet<DefinedVariable>();
        for (PsiElement child : getChildren()) {
            if (child instanceof BracketSetting) {
                BracketSetting bracket = (BracketSetting) child;
                if (bracket.isArguments()) {
                    for (PsiElement argument : bracket.getChildren()) {
                        if (argument instanceof Argument) {
                            for (PsiElement definition : argument.getChildren()) {
                                if (definition instanceof DefinedVariable) {
                                    results.add((DefinedVariable) definition);
                                }
                            }
                        }
                    }
                }
            }
        }
        return results;
    }

    @Override
    public void subtreeChanged() {
        super.subtreeChanged();
        this.definedArguments = null;
        this.definedInlineVariables = null;
        this.pattern = null;
        this.invokedKeywords = null;
    }

    //  The full name of the keyword is case-, space- and underscore-insensitive, similarly as normal keyword names.
    @Override
    public boolean matches(String text) {
        if (text == null) {
            return false;
        }
        Pattern namePattern = this.pattern;
        if (namePattern == null) {
            namePattern = buildPattern(getNamespace(), getPresentableText().trim());
        }
        text = text.trim();
        if (this.embedded) {
            if (namePattern.matcher(text).matches())
                return true;
        } else {
            if (namePattern.matcher(text.replaceAll("[_ ]", "")).matches())
                return true;
        }
        Matcher prefix = this.namespacePattern.matcher(text);
        if (prefix.lookingAt()) {
            text = text.substring(prefix.end());
            if (this.embedded) {
                return namePattern.matcher(text).matches();
            } else {
                return namePattern.matcher(text.replaceAll("[_ ]", "")).matches();
            }
        } else {
            return false;
        }
    }

    @Override
    public PsiElement reference() {
        return this;
    }

    @Override
    public String getNamespace() {
        String name = this.namespace;
        if (name == null) {
            PsiFile file = this.getContainingFile();
            if (file != null) {
                name = file.getName();
                // remove the extension
                int index = name.lastIndexOf(DOT);
                if (index > 0) {
                    name = name.substring(0, index);
                }
            }
            this.namespace = name;
        }
        return name;
    }

    // Keyword names used in the test data are compared with method names to find the method implementing these keywords.
    // Name comparison is case-insensitive, and also spaces and underscores are ignored.
    // For example, the method hello maps to the keyword name Hello, hello or even h e l l o.
    // Similarly both the do_nothing and doNothing methods can be used as the Do Nothing keyword in the test data.
    //   Embedding arguments into keyword name
    // These kind of keywords are also used the same way as other keywords except that spaces and underscores are not ignored in their names.
    // They are, however, case-insensitive like other keywords.
    // For example, the keyword in the example above could be used like select x from list, but not like Select x fromlist.
    private Pattern buildPattern(String namespace, String text) {
        Matcher matcher = PATTERN.matcher(text);

        String result = "";
        if (matcher.matches()) {
            result = buildPatternEmbedding(text);
            this.embedded = true;
        } else {
            result = text.length() > 0 ? Pattern.quote(text.replaceAll("[_ ]", "")) : text;
            this.embedded = false;
        }
        this.namespacePattern = Pattern.compile(Pattern.quote(namespace != null && namespace.length() > 0 ? namespace + DOT : ""), Pattern.CASE_INSENSITIVE);
        // this.embedded, this.namespacePattern is implicit in this.pattern, so assign this.pattern at last.
        this.pattern = Pattern.compile(result, Pattern.CASE_INSENSITIVE);
        return this.pattern;
    }

    private String buildPatternEmbedding(String text) {
        Matcher matcher = PATTERN.matcher(text);

        String result = "";
        if (matcher.matches()) {
            String start = matcher.group(1);
            String end = buildPatternEmbedding(matcher.group(3));

            if (start.length() > 0) {
                result = Pattern.quote(start);
            }
            result += ANY;
            if (end.length() > 0) {
                result += end;
            }
        } else {
            result = text.length() > 0 ? Pattern.quote(text) : text;
        }
        return result;
    }

    @Override
    public String getKeywordName() {
        return getPresentableText();
    }

    @Override
    public boolean hasArguments() {
        return !getArguments().isEmpty();
    }

    @Nullable
    @Override
    public PsiElement getNameIdentifier() {
        return PsiTreeUtil.findChildOfType(this, KeywordDefinitionId.class);
    }

    @Override
    @NotNull
    public Icon getIcon(int flags) {
        Heading heading = PsiTreeUtil.getParentOfType(this, Heading.class);
        if (heading != null && heading.containsTestCases()) {
            return RobotIcons.TEST_CASE;
        } else {
            return RobotIcons.KEYWORD_DEFINITION;
        }
    }

    @Override
    public PsiElement setName(@NotNull String name) throws IncorrectOperationException {
        super.setName(name);
        KeywordDefinitionImpl newElement = new ExtRobotPsiUtils(this).createKeywordDefinitionImpl(name);
        this.getNode().replaceChild(this.getNode().getFirstChildNode(), newElement.getNode().getFirstChildNode());
        return this;
    }

    @Nullable
    @Override
    public String getDocumentation() {
        BracketSetting setting = findBracketSetting(BracketSetting::isDocumentation);
        if (setting == null) {
            return null;
        }
        List<String> values = setting.getValues();
        if (values.isEmpty()) {
            return null;
        }
        // A documentation may be split over several rows; they belong together.
        return String.join("\n", values);
    }

    @NotNull
    @Override
    public List<String> getArgumentsTexts() {
        BracketSetting setting = findBracketSetting(BracketSetting::isArguments);
        return setting == null ? new ArrayList<>() : setting.getValues();
    }

    @NotNull
    @Override
    public List<String> getTags() {
        BracketSetting setting = findBracketSetting(BracketSetting::isTags);
        return setting == null ? new ArrayList<>() : setting.getValues();
    }

    @Nullable
    @Override
    public String getTimeout() {
        return getSingleValue(BracketSetting::isTimeout);
    }

    @Nullable
    @Override
    public String getReturnValue() {
        return getSingleValue(BracketSetting::isReturn);
    }

    @Nullable
    @Override
    public String getSetup() {
        return getFollowingKeyword(BracketSetting::isSetup);
    }

    @Nullable
    @Override
    public String getTeardown() {
        return getFollowingKeyword(BracketSetting::isTeardown);
    }

    @Nullable
    private String getSingleValue(@NotNull Predicate<BracketSetting> predicate) {
        BracketSetting setting = findBracketSetting(predicate);
        if (setting == null) {
            return null;
        }
        List<String> values = setting.getValues();
        return values.isEmpty() ? null : String.join(" ", values);
    }

    /**
     * The keyword invoked by a bracket setting such as {@code [Setup]} or
     * {@code [Teardown]}. Unlike most bracket settings, these do not carry the
     * keyword as a value cell: the keyword follows the setting as a separate
     * statement, so it has to be looked up as the next sibling.
     *
     * @param predicate identifies the setting to look for.
     * @return the invoked keyword, or {@code null} when the keyword does not invoke one.
     */
    @Nullable
    private String getFollowingKeyword(@NotNull Predicate<BracketSetting> predicate) {
        BracketSetting setting = findBracketSetting(predicate);
        if (setting == null) {
            return null;
        }
        PsiElement sibling = setting.getNextSibling();
        while (sibling instanceof com.intellij.psi.PsiWhiteSpace) {
            sibling = sibling.getNextSibling();
        }
        if (sibling instanceof KeywordStatement) {
            KeywordInvokable invokable = ((KeywordStatement) sibling).getInvokable();
            if (invokable != null) {
                return invokable.getPresentableText();
            }
        }
        return null;
    }

    @Nullable
    private BracketSetting findBracketSetting(@NotNull Predicate<BracketSetting> predicate) {
        for (BracketSetting setting : PsiTreeUtil.getChildrenOfTypeAsList(this, BracketSetting.class)) {
            if (predicate.test(setting)) {
                return setting;
            }
        }
        return null;
    }
}
