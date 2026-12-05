package com.github.nghiatm.robotframeworkplugin;

import com.github.nghiatm.robotframeworkplugin.psi.RobotKeywordProvider;
import com.github.nghiatm.robotframeworkplugin.psi.RobotLexer;
import com.github.nghiatm.robotframeworkplugin.psi.RobotTokenTypes;
import com.intellij.psi.tree.IElementType;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Plain-JUnit smoke tests for the lexer behaviour fixed for the RF reserved-word / inline-python
 * ticket. They instantiate the production {@link RobotLexer}; no IntelliJ application bootstrap is
 * required, so they run quickly on every build.
 */
public class RobotLexerSmokeTest {

    private static final String KEYWORD = "*** Keywords ***\nK\n";

    private List<String> tokens(String text) {
        RobotLexer lexer = new RobotLexer(RobotKeywordProvider.getInstance());
        lexer.start(text, 0, text.length(), 0);
        List<String> result = new ArrayList<>();
        while (lexer.getTokenType() != null) {
            IElementType type = lexer.getTokenType();
            if (type != RobotTokenTypes.WHITESPACE && type != RobotTokenTypes.COMMENT) {
                result.add(type + "|" + text.substring(lexer.getTokenStart(), lexer.getTokenEnd()));
            }
            if (lexer.getTokenEnd() >= text.length()) {
                break;
            }
            lexer.advance();
        }
        return result;
    }

    @Test
    public void inlinePythonEvaluationIsSingleVariable() {
        List<String> tokens = tokens(KEYWORD + "    Log    ${{ 1 + 2 }}\n");
        assertTrue("inline python must be one token: " + tokens, tokens.contains("VARIABLE|${{ 1 + 2 }}"));
    }

    @Test
    public void inlinePythonWithDictLiteral() {
        List<String> tokens = tokens(KEYWORD + "    Log    ${{ {'a': 1} }}\n");
        assertTrue("nested braces: " + tokens, tokens.contains("VARIABLE|${{ {'a': 1} }}"));
    }

    @Test
    public void whileOptionsAreArguments() {
        List<String> tokens = tokens(KEYWORD + "    WHILE    True    limit=100    on_limit=pass\n    END\n");
        assertTrue(tokens.contains("RESERVED_WORD|WHILE"));
        assertTrue("condition: " + tokens, tokens.contains("ARGUMENT|True"));
        assertTrue("limit option: " + tokens, tokens.contains("ARGUMENT|limit=100"));
        assertTrue("on_limit option: " + tokens, tokens.contains("ARGUMENT|on_limit=pass"));
        assertFalse("limit must not be a keyword: " + tokens, tokens.contains("KEYWORD|limit=100"));
    }

    @Test
    public void returnArguments() {
        List<String> tokens = tokens(KEYWORD + "    RETURN    a    b\n");
        assertTrue(tokens.contains("RESERVED_WORD|RETURN"));
        assertTrue("first arg: " + tokens, tokens.contains("ARGUMENT|a"));
        assertTrue("second arg: " + tokens, tokens.contains("ARGUMENT|b"));
        assertFalse("return arg must not be a keyword: " + tokens, tokens.contains("KEYWORD|a"));
    }

    @Test
    public void varTargetAndValues() {
        List<String> tokens = tokens(KEYWORD + "    VAR    ${TEST}    test value    scope=TEST\n");
        assertTrue(tokens.contains("RESERVED_WORD|VAR"));
        assertTrue("target definition: " + tokens, tokens.contains("VARIABLE_DEFINITION|${TEST}"));
        assertTrue("value: " + tokens, tokens.contains("ARGUMENT|test value"));
        assertTrue("scope option: " + tokens, tokens.contains("ARGUMENT|scope=TEST"));
        assertFalse("value must not be a keyword: " + tokens, tokens.contains("KEYWORD|test value"));
    }

    @Test
    public void varMultilineWithSeparator() {
        List<String> tokens = tokens(KEYWORD
                + "    VAR    ${multiline}    This is another longer value.\n"
                + "    ...    This time there is a custom separator.\n"
                + "    ...    As the result this becomes a multiline string.\n"
                + "    ...    separator=\\n\n");
        assertTrue(tokens.toString(), tokens.contains("RESERVED_WORD|VAR"));
        assertTrue(tokens.toString(), tokens.contains("VARIABLE_DEFINITION|${multiline}"));
        assertTrue(tokens.toString(), tokens.contains("ARGUMENT|This is another longer value."));
        assertTrue(tokens.toString(), tokens.contains("ARGUMENT|separator=\\n"));
        assertFalse("value cell must not be a keyword: " + tokens,
                tokens.contains("KEYWORD|This is another longer value."));
        assertFalse("separator option must not be a keyword: " + tokens,
                tokens.contains("KEYWORD|separator=\\n"));
    }

    @Test
    public void inlineIfBodyStaysKeyword() {
        List<String> tokens = tokens(KEYWORD + "    IF    $x    Log    yes\n    END\n");
        assertTrue(tokens.contains("RESERVED_WORD|IF"));
        assertTrue("inline body keyword: " + tokens, tokens.contains("KEYWORD|Log"));
    }
}
