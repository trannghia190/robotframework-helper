package com.github.nghiatm.robotframeworkplugin.psi.element;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.ide.icons.RobotIcons;
import com.github.nghiatm.robotframeworkplugin.psi.RobotProjectData;
import com.github.nghiatm.robotframeworkplugin.psi.dto.ImportType;
import com.github.nghiatm.robotframeworkplugin.psi.dto.VariableStatementDto;
import com.github.nghiatm.robotframeworkplugin.psi.ref.PythonResolver;
import com.github.nghiatm.robotframeworkplugin.psi.ref.RobotPythonClass;
import com.github.nghiatm.robotframeworkplugin.psi.ref.RobotPythonFile;
import com.github.nghiatm.robotframeworkplugin.psi.util.PerformanceCollector;
import com.github.nghiatm.robotframeworkplugin.psi.util.VariableStatementUtil;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.containers.MultiMap;
import com.jetbrains.python.psi.PyClass;
import com.jetbrains.python.psi.PyFile;
import com.jetbrains.python.psi.PyFunction;
import com.jetbrains.python.psi.stubs.PyFunctionNameIndex;
import com.jetbrains.python.psi.stubs.PyModuleNameIndex;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * @author Stephen Abrams
 */
public class HeadingImpl extends RobotPsiElementBase implements Heading {

    public static final String ROBOT_BUILT_IN = "BuiltIn";
    private static final String WITH_NAME = "WITH NAME";
    private static final String AS = "AS";
    private static Collection<DefinedVariable> BUILT_IN_VARIABLES = null;
    private Collection<KeywordInvokable> invokedKeywords;
    private MultiMap<String, KeywordInvokable> invokableReferences;
    private Collection<Variable> usedVariables;
    private Collection<DefinedKeyword> definedKeywords;
    private Collection<DefinedKeyword> testCases;
    private Collection<KeywordFile> keywordFiles;
    private Collection<PsiFile> referencedFiles;
    private Collection<DefinedVariable> declaredVariables;

    public HeadingImpl(@NotNull final ASTNode node) {
        super(node);
    }

    @Override
    public boolean isSettings() {
        // TODO: better OO
        String text = getPresentableText();
        return text.startsWith("*** Setting");
    }

    private boolean containsVariables() {
        // TODO: better OO
        String text = getPresentableText();
        return text.startsWith("*** Variable");
    }

    @Override
    public boolean containsTestCases() {
        // TODO: better OO
        String text = getPresentableText();
        return text.matches("^\\*\\*\\* (Test Case|Task).*");
    }

    @Override
    public boolean containsKeywordDefinitions() {
        // TODO: better OO
        String text = getPresentableText();
        return text.startsWith("*** Keyword") || text.startsWith("*** User Keyword");
    }

    private boolean containsImports() {
        return isSettings();
    }

    @Override
    public void subtreeChanged() {
        super.subtreeChanged();
        clearProjectResolutionCaches();
        if (isSettings()) {
            this.keywordFiles = null;
            PsiFile file = getContainingFile();
            if (file instanceof RobotFile) {
                ((RobotFile) file).importsChanged();
            }
        }
        if (containsKeywordDefinitions())
            this.definedKeywords = null;
        if (containsTestCases())
            this.testCases = null;
        if (containsVariables())
            this.declaredVariables = null;

        this.invokedKeywords = null;
        this.invokableReferences = null;
        this.usedVariables = null;
        this.referencedFiles = null;
        this.declaredVariables = null;
    }

    @Override
    public void importsChanged() {
        clearProjectResolutionCaches();
        this.definedKeywords = null;
        this.testCases = null;
        this.keywordFiles = null;
        this.invokedKeywords = null;
        this.invokableReferences = null;
        this.usedVariables = null;
        this.referencedFiles = null;
        this.declaredVariables = null;
    }

    private void clearProjectResolutionCaches() {
        VirtualFile virtualFile = getContainingFile().getOriginalFile().getVirtualFile();
        String filePath = virtualFile == null ? null : virtualFile.getPath();
        RobotProjectData projectData = RobotProjectData.getInstance(getProject());
        projectData.clearResolutionCachesForFile(filePath);
        projectData.clearAllLookupCaches();
    }

    @NotNull
    @Override
    public Collection<DefinedVariable> getDefinedVariables() {
        Collection<DefinedVariable> results = this.declaredVariables;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "defined variables");
            results = collectVariables();
            this.declaredVariables = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private Collection<DefinedVariable> collectVariables() {
        Collection<DefinedVariable> results = new LinkedHashSet<DefinedVariable>();
        if (containsVariables()) {
            for (PsiElement child : getChildren()) {
                if (child instanceof DefinedVariable) {
                    results.add((DefinedVariable) child);
                }
            }
        }
        addVariableStatements(results);
        // now only collect its own defined variable
        // all variable defined in imported files is processed in RobotFileImpl.java
        return results;
    }

    /**
     * Adds {@code VAR} statements with a non-local scope (TEST/SUITE/GLOBAL). They are visible
     * outside the keyword/test case where they are declared, so they are exposed at file level.
     * LOCAL variables stay scoped to their own keyword and are resolved there.
     */
    private void addVariableStatements(@NotNull Collection<DefinedVariable> results) {
        boolean inTestCases = containsTestCases();
        for (VariableDefinition definition : PsiTreeUtil.findChildrenOfType(this, VariableDefinition.class)) {
            String scope = VariableStatementUtil.getNonLocalScope(definition);
            if (scope == null) {
                continue;
            }
            VariableDefinitionId identifier = VariableStatementUtil.getIdentifier(definition);
            if (identifier == null) {
                continue;
            }
            if (VariableStatementUtil.TEST.equals(scope) && !inTestCases) {
                // a TEST scoped variable declared outside a test case stays local to its keyword
                continue;
            }
            KeywordDefinition enclosing = PsiTreeUtil.getParentOfType(definition, KeywordDefinition.class);
            results.add(new VariableStatementDto(identifier, identifier.getText(), scope, enclosing));
        }
    }

    @NotNull
    @Override
    public Collection<DefinedKeyword> getDefinedKeywords() {
        Collection<DefinedKeyword> results = this.definedKeywords;
        if (results == null || results.stream().anyMatch(k -> !k.isValid())) {
            PerformanceCollector debug = new PerformanceCollector(this, "defined keywords");
            results = collectDefinedKeywords();
            this.definedKeywords = results;
            debug.complete();
        }
        return results;
    }



    @Override
    public Optional<DefinedKeyword> getDefinedKeyword(String keywordName) {
        Collection<DefinedKeyword> results = this.definedKeywords;
        if (results == null) {
            if (!containsKeywordDefinitions()) {
                return Optional.empty();
            }
            return Arrays.stream(getChildren())
                    .filter(child -> child instanceof DefinedKeyword && ((DefinedKeyword) child).matches(keywordName))
                    .map(DefinedKeyword.class::cast).findFirst();
        } else {
            for (DefinedKeyword keyword : results) {
                if (keyword.matches(keywordName)) {
                    return Optional.of(keyword);
                }
            }
        }
        return Optional.empty();
    }

    @NotNull
    private Collection<DefinedKeyword> collectDefinedKeywords() {
        if (!containsKeywordDefinitions()) {
            return Collections.emptySet();
        }
        Collection<DefinedKeyword> results = new LinkedHashSet<DefinedKeyword>();
        for (PsiElement child : getChildren()) {
            if (child instanceof DefinedKeyword) {
                results.add(((DefinedKeyword) child));
            }
        }
        return results;
    }

    @NotNull
    @Override
    public Collection<DefinedKeyword> getTestCases() {
        Collection<DefinedKeyword> results = this.testCases;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "defined test cases");
            results = collectTestCases();
            this.testCases = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private Collection<DefinedKeyword> collectTestCases() {
        if (!containsTestCases()) {
            return Collections.emptySet();
        }
        Collection<DefinedKeyword> results = new LinkedHashSet<DefinedKeyword>();
        for (PsiElement child : getChildren()) {
            if (child instanceof DefinedKeyword) {
                ((KeywordDefinitionImpl)child).setIsTestCase(true);
                results.add(((DefinedKeyword) child));
            }
        }
        return results;
    }

    @NotNull
    @Override
    public Collection<PsiFile> getFilesFromInvokedKeywordsAndVariables() {
        Collection<PsiFile> results = this.referencedFiles;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "files from invoked keywords");
            results = collectReferencedFiles();
            this.referencedFiles = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private Collection<PsiFile> collectReferencedFiles() {
        Collection<PsiFile> results = new HashSet<PsiFile>();
        for (KeywordInvokable keyword : getInvokedKeywords()) {
            PsiReference reference = keyword.getReference();
            if (reference != null) {
                PsiElement resolved = reference.resolve();
                if (resolved != null) {
                    results.add(resolved.getContainingFile());
                }
            }
            addReferencedArguments(results, keyword);
        }
        for (Variable variable : getUsedVariables()) {
            PsiReference reference = variable.getReference();
            if (reference != null) {
                PsiElement resolved = reference.resolve();
                if (resolved != null) {
                    results.add(resolved.getContainingFile());
                }
            }
        }
        return results;
    }

    private void addReferencedArguments(@NotNull Collection<PsiFile> results, @NotNull KeywordInvokable keyword) {
        for (Argument argument : keyword.getArguments()) {
            PsiReference reference = argument.getReference();
            if (reference != null) {
                PsiElement resolved = reference.resolve();
                if (resolved != null) {
                    results.add(resolved.getContainingFile());
                }
            }
        }
    }

    @Override
    @NotNull
    public Collection<KeywordInvokable> getInvokedKeywords() {
        Collection<KeywordInvokable> results = this.invokedKeywords;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "invoked keywords");
            results = collectInvokedKeywords();
            this.invokedKeywords = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private Collection<KeywordInvokable> collectInvokedKeywords() {
        return PsiTreeUtil.findChildrenOfType(this, KeywordInvokable.class);
    }

    @NotNull
    @Override
    public Collection<KeywordInvokable> getKeywordReferences(@Nullable KeywordDefinition definition) {
        MultiMap<String, KeywordInvokable> references = getKeywordReferences();
        return definition == null ? Collections.<KeywordInvokable>emptySet() : references.get(definition.getPresentableText());
    }

    @NotNull
    private MultiMap<String, KeywordInvokable> getKeywordReferences() {
        MultiMap<String, KeywordInvokable> results = this.invokableReferences;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "keyword references");
            results = collectKeywordReferences();
            this.invokableReferences = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private MultiMap<String, KeywordInvokable> collectKeywordReferences() {
        MultiMap<String, KeywordInvokable> results = new MultiMap<String, KeywordInvokable>();
        for (KeywordInvokable invokable : getInvokedKeywords()) {
            PsiReference reference = invokable.getReference();
            if (reference != null) {
                PsiElement element = reference.resolve();
                if (element instanceof KeywordDefinition) {
                    results.putValue(
                            ((KeywordDefinition) element).getPresentableText(),
                            invokable
                    );
                }
            }
        }
        return results;
    }

    @NotNull
    private Collection<Variable> getUsedVariables() {
        Collection<Variable> results = this.usedVariables;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "used variables");
            results = collectUsedVariables();
            this.usedVariables = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private Collection<Variable> collectUsedVariables() {
        return PsiTreeUtil.findChildrenOfType(this, Variable.class);
    }

    @NotNull
    @Override
    public Collection<KeywordFile> getImportedFiles() {
        Collection<KeywordFile> results = this.keywordFiles;
        if (results == null) {
            PerformanceCollector debug = new PerformanceCollector(this, "imported files");
            results = collectImportFiles();
            this.keywordFiles = results;
            debug.complete();
        }
        return results;
    }

    @NotNull
    private Collection<KeywordFile> collectImportFiles() {
        if (! containsImports()) {
            return Collections.emptySet();
        }
        Collection<KeywordFile> files = new LinkedHashSet<KeywordFile>();
        Collection<Import> imports = PsiTreeUtil.findChildrenOfType(this, Import.class);
        for (Import imp : imports) {
            Argument argument = PsiTreeUtil.findChildOfType(imp, Argument.class);
            if (argument != null) {
                if (imp.isResource()) {
                    PsiElement resolution = resolveImport(argument);
                    if (resolution instanceof KeywordFile) {
                        files.add((KeywordFile) resolution);
                    }
                } else if (imp.isLibrary() || imp.isVariables()) {
                    // Resolve every candidate the import argument could map to
                    // (not just the first). For a `Library DateTime` line in a
                    // project where the user has both a custom `DateTime` class
                    // and the real `robot.libraries.DateTime` module installed,
                    // this is what feeds the "Multiple definitions found"
                    // chooser in RobotArgumentReference — otherwise
                    // resolveImport() returns null on ambiguity and the keyword
                    // catalog ends up with no entry for that import.
                    for (PsiElement resolved : resolveImportAll(argument)) {
                        PyClass resolution = PythonResolver.castClass(resolved);
                        if (resolution != null) {
                            String originalNamespace = getOriginalNamespace(argument, resolution);
                            files.add(new RobotPythonClass(getNamespace(imp, originalNamespace), originalNamespace, resolution,
                                    ImportType.getType(imp.getPresentableText())));
                        }
                        PyFile file = PythonResolver.castFile(PsiManager.getInstance(getProject()).findFile(resolved.getContainingFile().getVirtualFile()));
                        if (file != null && file.isValid()) {
                            String originalNamespace = getOriginalNamespace(argument, file);
                            files.add(new RobotPythonFile(getNamespace(imp, originalNamespace), originalNamespace, file,
                                    ImportType.getType(imp.getPresentableText())));
                        }
                    }
                }
            }
        }
        if (RobotOptionsProvider.getInstance(getProject()).searchChildKeywords()) {
            findChildrenClass(files, "keywords");
            // forcePatch(files);
        }
        return files;
    }


    /**
     * search sibling library by keywords
     * patch for SeleniumLibrary dynamic keywords
     * support all libraries that contain "keywords" package.
     *
     * @param files       all pyClass
     * @param libraryName default search is keywords.
     */
    void findChildrenClass(Collection<KeywordFile> files, String libraryName) {
        Collection<PyFile> fileList = PyModuleNameIndex.find(libraryName, getProject(), true);
        /* TODO: judge whether the PyFile is in subdirectory of a RobotPythonClass need import(in files)
           if no, don't import this library
           pyFile.getParent().getParent() ==
           RobotPythonClass.pythonClass.getContainingFile().getOriginalFile().getVirtualFile().getParent() ?
         */

        String withName = "";
        for (PyFile pyFile : fileList) {
            if (pyFile.getParent() != null) {
                boolean toBeAdded = false;
                if (pyFile.getParent().getParent() != null) {
                    String name = pyFile.getParent().getParent().getName();
                    for (KeywordFile file: files) {
                        if (file instanceof RobotPythonClass) {
                            if (((RobotPythonClass) file).getOriginalLibrary().equals(name)) {
                                withName = ((RobotPythonClass) file).getLibrary();
                                toBeAdded = true;
                                break;
                            }
                        } else if (file instanceof RobotPythonFile) {
                            if (((RobotPythonFile) file).getOriginalLibrary().equals(name)) {
                                withName = ((RobotPythonFile) file).getLibrary();
                                toBeAdded = true;
                                break;
                            }
                        }
                    }
                }
                if (toBeAdded) {
                    for (PsiFile psiFile : pyFile.getParent().getFiles()) {
                        // this is static library ,do not need to gen
                        //if (psiFile.getNextSibling() instanceof RobotFileImpl) {
                        if (psiFile instanceof RobotFileImpl) {
                            continue;
                        }
                        PsiElement[] all = psiFile.getChildren();
                        for (PsiElement psiElement : all) {
                            if (psiElement instanceof PyClass) {
                                files.add(new RobotPythonClass(withName, ((PyClass) psiElement).getName(), (PyClass) psiElement, ImportType.LIBRARY));
                            }
                        }
                    }
                }
            }
        }
    }

    public void forcePatch(Collection files, String originalNamespace) {
        //Force Patch by Selenium
        String[] sourcelist = {
                "open_browser",
                "get_cookies",
                "input_text_into_prompt",
                "get_webelement",
                "submit_form",
                "select_frame",
                "execute_javascript",
                "register_keyword_to_run_on_failure",
                "set_screenshot_directory",
                "get_list_items",
                "get_table_cell",
                "wait_for_condition",
                "active_drivers",
                "create_driver",
                "select_window"
        };
        for (String str : sourcelist) {
            Collection<PyFunction> funcs = PyFunctionNameIndex.find(str, getProject());
            for (PyFunction pyfunc : funcs) {
                PyClass cs = pyfunc.getContainingClass();
                files.add(new RobotPythonClass(cs.getName(), originalNamespace, cs, ImportType.LIBRARY));
            }
        }
    }

    /**
     * Gets the namespace of the current import.  This looks for the 'WITH NAME' tag or the 'AS' tag, else returns the first argument.
     *
     * @param imp     the import statement to get the namespace of.
     * @param originalNameSpace     the namespace from module or classname; aka the default namespace
     * @return the namespace of the import.
     */
    private String getNamespace(Import imp, String originalNameSpace) {
        Argument[] args = PsiTreeUtil.getChildrenOfType(imp, Argument.class);
        int index = -1;
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                Argument arg = args[i];
                if (WITH_NAME.equals(arg.getPresentableText()) || AS.equals(arg.getPresentableText())) {
                    index = i;
                    break;
                }
            }
        }
        String results = originalNameSpace;
        if (index > 0 && index + 1 < args.length) {
            results = args[index + 1].getPresentableText();
        }
        // after library path string replacement implemented, the file name may be changed
        // for my owner patch, with setting Selenium2Library=SeleniumLibrary
        else if (args.length >= 1 && originalNameSpace.equals("SeleniumLibrary")) {
            String oresult = args[0].getPresentableText();
            if (! oresult.contains(originalNameSpace)) {
                results = oresult.replaceAll("^.*/|\\.py$", "");
            }
        }
        return results;
    }

    private String getOriginalNamespace(Argument library, PsiElement resolved) {
        String results = library.getPresentableText();
        if (resolved instanceof PyClass) {
            results = ((PyClass) resolved).getName();
        } else if (resolved instanceof PyFile) {
            VirtualFile virtualFile = ((PyFile) resolved).getVirtualFile();
            String fileName = virtualFile.getName();
            if (fileName.equals("__init__.py")) {
                results = virtualFile.getParent().getName();
            } else {
                results = fileName.replaceAll("\\.py$", "");
            }
        }
        return results;
    }

    @Nullable
    private PsiElement resolveImport(@NotNull Argument argument) {
        PsiReference reference = argument.getReference();
        if (reference != null) {
            return reference.resolve();
        }
        return null;
    }

    /**
     * Multi-result variant of {@link #resolveImport}. Returns every PSI element
     * the argument can resolve to, not just the first. Used by
     * {@link #collectImportFiles} so that when a {@code Library X} line matches
     * more than one Python class (e.g. a user-defined {@code DateTime} class
     * alongside the real {@code robot.libraries.DateTime} module) every
     * candidate is registered as a separate keyword source. This is what feeds
     * the multi-resolution chooser in {@code RobotArgumentReference} and
     * {@code ResolverUtils.resolveAllKeywordsFromFile}.
     */
    @NotNull
    private Collection<PsiElement> resolveImportAll(@NotNull Argument argument) {
        PsiReference reference = argument.getReference();
        if (!(reference instanceof PsiPolyVariantReference)) {
            if (reference != null) {
                PsiElement single = reference.resolve();
                return single == null ? Collections.emptyList() : Collections.singletonList(single);
            }
            return Collections.emptyList();
        }
        ResolveResult[] results = ((PsiPolyVariantReference) reference).multiResolve(false);
        List<PsiElement> elements = new ArrayList<>(results.length);
        for (ResolveResult result : results) {
            PsiElement element = result.getElement();
            if (element != null) {
                elements.add(element);
            }
        }
        return elements;
    }

    @Override
    @NotNull
    public Icon getIcon(int flags) {
        return RobotIcons.HEADING;
    }
}