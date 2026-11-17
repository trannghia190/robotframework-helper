package com.github.nghiatm.robotframeworkplugin.ide.inspections.compilation;

import com.github.nghiatm.robotframeworkplugin.RobotBundle;
import com.github.nghiatm.robotframeworkplugin.ide.inspections.SimpleRobotInspection;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.util.PatternUtil;
import com.intellij.codeInspection.LocalInspectionToolSession;
import com.intellij.openapi.util.Key;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * @author mrubino
 * @since 2014-06-07
 */
public class RobotKeywordNotFound extends SimpleRobotInspection {

    private static final Key<Set<String>> KEYWORD_RESOLVE_CACHE_KEY = Key.create("RobotKeywordNotFound.ResolveCache");

    @Nls
    @NotNull
    @Override
    public String getDisplayName() {
        return RobotBundle.message("INSP.NAME.keyword.undefined");
    }

    private static final Pattern SKIP_PATTERN = Pattern.compile("IN(?: (?:RANGE|ENUMERATE|ZIP))?|WHILE|GROUP|END");

    @Override
    public boolean skip(PsiElement element) {
        return skip(element, false, null);
    }

    @Override
    public boolean skip(PsiElement element, boolean isOnTheFly, LocalInspectionToolSession session) {
        if (!(element instanceof KeywordInvokable)) {
            return true;
        }

        String text = ((KeywordInvokable) element).getPresentableText();
        if (SKIP_PATTERN.matcher(text).matches()) {
            return true;
        }
        // Robot Framework allows a setup or teardown keyword to be given as a
        // variable (e.g. `Suite Setup    ${SETUP}`), in which case the keyword is
        // only known at runtime. The lexer emits a KEYWORD token for it, so it
        // would otherwise be reported as an undefined keyword.
        if (PatternUtil.isVariableText(text)) {
            return true;
        }

        Set<String> sessionCache = null;
        if (isOnTheFly && session != null) {
            sessionCache = session.getUserData(KEYWORD_RESOLVE_CACHE_KEY);
            if (sessionCache == null) {
                sessionCache = new HashSet<>();
                session.putUserData(KEYWORD_RESOLVE_CACHE_KEY, sessionCache);
            }
            if (sessionCache.contains(text)) {
                return true;
            }
        }

        PsiReference reference = element.getReference();
        // For poly-variant references we cannot rely on `resolve()` alone:
        // `PsiPolyVariantReferenceBase.resolve()` returns `null` whenever the
        // resolution produces 2+ candidates so the IDE can show its "Multiple
        // definitions found" chooser. A keyword that resolves to N>1
        // definitions is *not* "undefined", and the inspection must not
        // underline it as such.
        if (reference instanceof PsiPolyVariantReference) {
            ResolveResult[] results = ((PsiPolyVariantReference) reference).multiResolve(false);
            if (results.length > 0) {
                if (sessionCache != null) {
                    sessionCache.add(text);
                }
                return true;
            }
        } else if (reference != null && reference.resolve() != null) {
            if (sessionCache != null) {
                sessionCache.add(text);
            }
            return true;
        }

        return false;
    }

    @Override
    public String getMessage() {
        return RobotBundle.message("INSP.keyword.undefined");
    }

    @NotNull
    @Override
    protected String getGroupNameKey() {
        return "INSP.GROUP.compilation";
    }
}
