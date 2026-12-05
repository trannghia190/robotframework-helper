package com.github.nghiatm.robotframeworkplugin.ide.inspections.compilation;

import com.github.nghiatm.robotframeworkplugin.RobotBundle;
import com.github.nghiatm.robotframeworkplugin.ide.inspections.SimpleRobotInspection;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.BracketSetting;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordStatement;
import com.github.nghiatm.robotframeworkplugin.psi.element.Variable;
import com.github.nghiatm.robotframeworkplugin.psi.util.RobotUtil;
import com.intellij.codeInspection.LocalInspectionToolSession;
import com.intellij.openapi.util.Key;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author mrubino
 * @since 2014-06-18
 */
public class RobotVariableNotFound extends SimpleRobotInspection {

    private static final Pattern SYSTEM_ENV_VARIABLE_PATTERN = Pattern.compile("%\\{(.*)\\}");
    private static final Key<Set<String>> VARIABLE_RESOLVE_CACHE_KEY = Key.create("RobotVariableNotFound.ResolveCache");

    @Nls
    @NotNull
    @Override
    public String getDisplayName() {
        return RobotBundle.message("INSP.NAME.variable.undefined");
    }

    @Override
    public boolean skip(PsiElement element) {
        return skip(element, false, null);
    }

    @Override
    public boolean skip(PsiElement element, boolean isOnTheFly, LocalInspectionToolSession session) {
        if (!(element instanceof Variable)) {
            return true;
        }

        Variable variable = (Variable) element;
        // inline Python evaluation (${{ ... }}) is an expression, not a variable reference
        if (element.getText().startsWith("${{")) {
            return true;
        }
        if (StringUtils.isNotEmpty(element.getText())) {
            try {
                if (RobotUtil.isChildOf(element, BracketSetting.class)) {
                    return true;
                }
            } catch (Exception ignored) {
            }

            Matcher matcher = SYSTEM_ENV_VARIABLE_PATTERN.matcher(element.getText().trim());
            if (matcher.find()) {
                String variableName = matcher.group(1);
                if (StringUtils.isNotEmpty(variableName) && StringUtils.isNotEmpty(System.getenv(variableName))) {
                    return true;
                }
            }
        }

        if (variable.isNested()) {
            return true;
        }

        PsiElement argumentOrContainer = element.getParent();
        PsiElement container = argumentOrContainer;
        if (container instanceof Argument) {
            container = container.getParent();
        }
        if (container instanceof KeywordStatement) {
            if (((KeywordStatement) container).getGlobalVariable() != null && argumentOrContainer instanceof Argument) {
                List<Argument> arguments = ((KeywordStatement) container).getArguments();
                if (arguments.size() > 1 && argumentOrContainer == arguments.get(0)) {
                    return true;
                }
            }
        }

        String cacheKey = variable.getPresentableText();
        Set<String> sessionCache = null;
        if (isOnTheFly && session != null) {
            sessionCache = session.getUserData(VARIABLE_RESOLVE_CACHE_KEY);
            if (sessionCache == null) {
                sessionCache = new HashSet<>();
                session.putUserData(VARIABLE_RESOLVE_CACHE_KEY, sessionCache);
            }
            if (sessionCache.contains(cacheKey)) {
                return true;
            }
        }

        PsiReference reference = element.getReference();
        // Poly-variant references: 2+ candidates are still "found" — only a
        // zero-length result means the variable is truly undefined. The
        // single-result path keeps the legacy check.
        if (reference instanceof PsiPolyVariantReference) {
            ResolveResult[] results = ((PsiPolyVariantReference) reference).multiResolve(false);
            if (results.length > 0) {
                if (sessionCache != null) {
                    sessionCache.add(cacheKey);
                }
                return true;
            }
        } else if (reference != null && reference.resolve() != null) {
            if (sessionCache != null) {
                sessionCache.add(cacheKey);
            }
            return true;
        }
        return false;
    }

    @Override
    public String getMessage() {
        return RobotBundle.message("INSP.variable.undefined");
    }

    @NotNull
    @Override
    protected String getGroupNameKey() {
        return "INSP.GROUP.compilation";
    }
}
