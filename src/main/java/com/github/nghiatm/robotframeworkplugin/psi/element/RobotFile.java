package com.github.nghiatm.robotframeworkplugin.psi.element;

import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Optional;

/**
 * @author Stephen Abrams
 */
public interface RobotFile extends PsiFile {

    /**
     * @return locally defined keywords.
     */
    @NotNull
    Collection<DefinedKeyword> getDefinedKeywords();

    Optional<DefinedKeyword> getDefinedKeyword(String name);

    /**
     * @return all files that contain references to invoked keywords and used variables.
     */
    @NotNull
    Collection<PsiFile> getFilesFromInvokedKeywordsAndVariables();

    /**
     * Gets all the imported keyword files that are considered in scope for this file.  This
     * includes python libraries and robot resource files.
     *
     * @return a collection of keyword files that this files knows about.
     */
    @NotNull
    Collection<KeywordFile> getImportedFiles(boolean includeTransitive, boolean isIncludeBuiltin);

    @NotNull
    Collection<DefinedVariable> getDefinedVariables();
    
    void importsChanged();

    @NotNull
    Collection<KeywordInvokable> getKeywordReferences(@Nullable KeywordDefinition definition);
}
