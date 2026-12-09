package com.github.nghiatm.robotframeworkplugin;

import com.github.nghiatm.robotframeworkplugin.psi.util.PatternUtil;
import org.junit.Test;

import java.util.regex.Pattern;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Plain-JUnit tests for {@link PatternUtil#getVariablePattern(String)}, focusing on the
 * Robot Framework variable type annotation syntax ({@code ${example: int}}).
 */
public class PatternUtilSmokeTest {

    private static boolean matches(String definition, String reference) {
        Pattern pattern = Pattern.compile(PatternUtil.getVariablePattern(definition), Pattern.CASE_INSENSITIVE);
        return pattern.matcher(reference).matches();
    }

    @Test
    public void typedDefinitionMatchesPlainReference() {
        // ${example: int} declares variable `example`; a reference ${example} must match.
        assertTrue(matches("${example: int}", "${example}"));
        assertTrue(matches("${a: int}", "${a}"));
    }

    @Test
    public void colonWithoutSpaceIsPartOfTheName() {
        // ${a:int} (no space) defines a variable literally named "a:int".
        assertTrue(matches("${a:int}", "${a:int}"));
        assertFalse("a reference to ${a} must not match ${a:int}", matches("${a:int}", "${a}"));
    }

    @Test
    public void plainDefinitionStillMatches() {
        assertTrue(matches("${a}", "${a}"));
    }
}
