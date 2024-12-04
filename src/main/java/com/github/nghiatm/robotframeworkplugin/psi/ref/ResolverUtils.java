package com.github.nghiatm.robotframeworkplugin.psi.ref;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.github.nghiatm.robotframeworkplugin.psi.RobotFeatureFileType;
import com.github.nghiatm.robotframeworkplugin.psi.dto.ImportType;
import com.github.nghiatm.robotframeworkplugin.psi.element.Argument;
import com.github.nghiatm.robotframeworkplugin.psi.element.DefinedKeyword;
import com.github.nghiatm.robotframeworkplugin.psi.element.DefinedVariable;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordDefinition;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordFile;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordInvokable;
import com.github.nghiatm.robotframeworkplugin.psi.element.KeywordStatement;
import com.github.nghiatm.robotframeworkplugin.psi.element.RobotFile;
import com.github.nghiatm.robotframeworkplugin.psi.element.VariableDefinition;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiReference;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author mrubino
 * @since 2014-06-16
 */
public class ResolverUtils {

    private static final Pattern VARIABLE_BASENAME = Pattern.compile("([\\$\\@\\%\\&]\\{[a-zA-Z0-9 _]+)[^a-zA-Z0-9 _}].*");
    private static final Pattern IF_ELSE_PATTERN = Pattern.compile("IF|ELSE( IF)?");
    private static final Pattern VARIABLE_IS_NUMBER = Pattern.compile("\\$\\{[-+]?[0-9.]+\\b.*");
    private static final Pattern TRY_EXCEPT_PATTERN = Pattern.compile("TRY|EXCEPT|FINALLY");


    private ResolverUtils() {
    }

    @Nullable
    public static PsiElement resolveKeywordFromFile(@Nullable String keywordText, @Nullable PsiFile file) {
        if (keywordText == null) {
            return null;
        } else if (file == null) {
            return null;
        } else if (!(file instanceof RobotFile)) {
            return null;
        } else if (IF_ELSE_PATTERN.matcher(keywordText).matches()) {
            keywordText = "Run Keyword If";
        } else if (TRY_EXCEPT_PATTERN.matcher(keywordText).matches()) {
            keywordText = "Run Keyword And Ignore Error";
        } else if (keywordText.equals("CONTINUE")) {
            keywordText = "Continue For Loop";
        } else if (keywordText.equals("BREAK")) {
            keywordText = "Exit For Loop";
        } else if (keywordText.equals("RETURN")) {
            keywordText = "Return From Keyword";
        } else if (keywordText.equals("VAR")) { //still not exactly correct
            keywordText = "Set Variable";
        }
        if(keywordText.contains("=")){
            //validate for not keyword name
            return null;
        }

        RobotFile currentRobotFile = (RobotFile) file;
        PsiElement result = doResolveKeyword(currentRobotFile.getProject(), keywordText, Collections.singleton(currentRobotFile), true);
        if (result == null){
            Set<RobotFile> robotFiles = new HashSet<>();

            String[] additionalPaths = RobotOptionsProvider.getInstance().getAdditionalResolveImport().split(";");
            for(String path : additionalPaths){
                robotFiles.addAll(getAllFilesInFolder(file.getProject(), path));
            }
            String[] pythonPaths = RobotOptionsProvider.getInstance().getPythonPath().split(";");
            for(String pythonPath: pythonPaths){
                if (StringUtils.isNotBlank(pythonPath)) {
                    robotFiles.addAll(getAllFilesInFolder(file.getProject(), pythonPath));
                }
            }
            result = doResolveKeyword(file.getProject(), keywordText, robotFiles, false);
        }

        return result;
    }

    private static PsiElement doResolveKeyword(Project project, String keywordText, Set<RobotFile> robotFiles, boolean isIncludeBuiltin){
        Set<KeywordFile> importFiles = new HashSet<>();
        for (RobotFile robotFile : robotFiles) {
            // Search in the current file
            @Nullable String finalKeywordText = keywordText;
            Optional<DefinedKeyword> match = robotFile.getDefinedKeyword(finalKeywordText);
            if (match.isPresent()) return match.get().reference();

            // Include transitive imports based on the project options
            boolean includeTransitive = RobotOptionsProvider.getInstance(project).allowTransitiveImports();
            importFiles.addAll(robotFile.getImportedFiles(includeTransitive, isIncludeBuiltin));

        }
        // Search in imported files
        for (KeywordFile imported : importFiles) {
            if (imported.getImportType() == ImportType.RESOURCE || imported.getImportType() == ImportType.LIBRARY) {
                Optional<DefinedKeyword> match = imported.getDefinedKeyword(keywordText);
                if (match.isPresent()) return match.get().reference();
            }
        }
        return null;
    }

    // Method to get all files in a folder recursively
    public static List<RobotFile> getAllFilesInFolder(Project project, String folderPath) {
        VirtualFile targetFolder = LocalFileSystem.getInstance().findFileByNioFile(Paths.get(folderPath));

        List<RobotFile> fileList = new ArrayList<>();
        if (targetFolder != null && targetFolder.isDirectory()) {
            getAllFiles(project, targetFolder, fileList); // Recursively gather all files
        }
        return fileList;
    }

    // Helper method to recursively add files to the list
    private static void getAllFiles(Project project, VirtualFile folder, List<RobotFile> fileList) {
        for (VirtualFile file : folder.getChildren()) {
            if (file.isDirectory()) {
//                getAllFiles(file, fileList); // Recurse for subdirectories
            } else {
                if(file.getFileType() instanceof RobotFeatureFileType){
                    RobotFile robotFile = (RobotFile) PsiManager.getInstance(project).findFile(file);
                    if(robotFile != null){
                        fileList.add(robotFile); // Add files to the list
                    }
                }
            }
        }
    }

    @Nullable
    public static PsiElement resolveVariableFromFile(@Nullable String variableText, @Nullable PsiFile file) {
        if (variableText == null) {
            return null;
        } else if (file == null) {
            return null;
        } else if (!(file instanceof RobotFile)) {
            return null;
        }
        RobotFile robotFile = (RobotFile) file;
        for (DefinedVariable variable : robotFile.getDefinedVariables()) {
            if (variable.matches(variableText)) {
                return variable.reference();
            }
        }
        Matcher m = VARIABLE_BASENAME.matcher(variableText);
        if (m.matches()) {
            String baseName = m.group(1) + "}";
            for (DefinedVariable variable : robotFile.getDefinedVariables()) {
                if (variable.matches(baseName)) {
                    return variable.reference();
                }
            }
        }

        // ROBOTFRAMEWORK only import variable from Variable and Resource
        // following code done in RobotFileImpl.getDefinedVariables()
//        boolean includeTransitive = RobotOptionsProvider.getInstance(file.getProject()).allowTransitiveImports();
//        for (KeywordFile imported : robotFile.getImportedFiles(includeTransitive)) {
//            for (DefinedVariable variable : imported.getDefinedVariables()) {
//                if (variable.matches(variableText)) {
//                    return variable.reference();
//                }
//            }
//        }
        // TODO: __init__ files...
        return null;
    }

    @Nullable
    public static PsiElement resolveVariableFromStatement(@Nullable String variableText, @Nullable PsiElement parent,
                                                          boolean allowGlobalVariables) {
        if (variableText == null) {
            return null;
        } else if (parent == null) {
            return null;
        }
        if (parent instanceof Argument || parent instanceof KeywordInvokable) {
            parent = parent.getParent();
        }
        PsiElement containingStatement = parent.getParent();
        if (containingStatement instanceof VariableDefinition) {
            parent = containingStatement;
            containingStatement = containingStatement.getParent();
        }
        if (containingStatement instanceof KeywordDefinition) {
            // we want to go backwards to get the latest setter
            PsiElement[] children = containingStatement.getChildren();
            boolean seenParent = false;
            for (int i = children.length - 1; i >= 0; i--) {
                PsiElement child = children[i];
                // skip everything until we go past ourselves
                if (child == parent) {
                    seenParent = true;
                    continue;
                }
                if (!seenParent) {
                    continue;
                }
                // now start checking for definitions
                if (child instanceof DefinedVariable) {
                    // ${x}  some keyword results
                    if (((DefinedVariable) child).matches(variableText)) {
                        return child;
                    }
                } else if (child instanceof KeywordStatement) {
                    PsiElement reference = allowGlobalVariables ? walkKeyword((KeywordStatement) child, variableText) : null;
                    if (reference != null) {
                        return reference;
                    }
                }
            }
            for (DefinedVariable variable : ((KeywordDefinition) containingStatement).getDeclaredVariables()) {
                if (variable.matches(variableText)) {
                    return variable.reference();
                }
            }
        }
        if (VARIABLE_IS_NUMBER.matcher(variableText).matches()) {
            // just return something, for number it don't need resolving
            return parent;
        }
        return null;
    }

    /**
     * Walks the keyword tree looking for global variable setting keywords.
     * This only includes variables that are set in this manner as everything else
     * is out of scope.
     *
     * @param statement            the keyword statement to find a variable in.
     * @param text                 the variable text we are looking for.
     * @return the matching definition if it exists; null otherwise.
     */
    @Nullable
    private static PsiElement walkKeyword(@Nullable KeywordStatement statement, String text) {
        if (statement == null) {
            return null;
        }
        // set test variable  ${x}  ${y}
        DefinedVariable variable = statement.getGlobalVariable();
        if (variable != null && variable.matches(text)) {
            return variable.reference();
        } else {
            KeywordInvokable invokable = statement.getInvokable();
            if (invokable != null) {
                PsiReference reference = invokable.getReference();
                if (reference != null) {
                    PsiElement resolved = reference.resolve();
                    if (resolved instanceof KeywordDefinition) {
                        List<KeywordInvokable> keywords = ((KeywordDefinition) resolved).getInvokedKeywords();
                        Collections.reverse(keywords);
                        for (KeywordInvokable invoked : keywords) {
                            PsiElement parent = invoked.getParent();
                            if (parent instanceof KeywordStatement) {
                                PsiElement result = walkKeyword((KeywordStatement) parent, text);
                                if (result != null) {
                                    return result;
                                }
                            }
                        }
                    }
                }
            }
        }
        return null;
    }
}
