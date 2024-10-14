package com.github.nghiatm.robotframeworkplugin.psi.element;

import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Optional;

/**
 * @author Stephen Abrams
 */
public interface Heading extends RobotStatement {

    boolean isSettings();

    boolean containsTestCases();

    boolean containsKeywordDefinitions();

    @NotNull
    Collection<KeywordFile> getImportedFiles();

    @NotNull
    Collection<DefinedKeyword> getDefinedKeywords();

    Optional<DefinedKeyword> getDefinedKeyword(String name);

    @NotNull
    Collection<DefinedKeyword> getTestCases();

    @NotNull
    Collection<PsiFile> getFilesFromInvokedKeywordsAndVariables();

    @NotNull
    Collection<DefinedVariable> getDefinedVariables();

    void importsChanged();

    @NotNull
    Collection<KeywordInvokable> getInvokedKeywords();

    @NotNull
    Collection<KeywordInvokable> getKeywordReferences(@Nullable KeywordDefinition definition);
}
