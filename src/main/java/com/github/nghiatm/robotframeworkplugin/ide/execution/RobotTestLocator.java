package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.Location;
import com.intellij.execution.PsiLocation;
import com.intellij.execution.testframework.sm.runner.SMTestLocator;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;

/**
 * Resolves the {@code robot://<absolute path>#<line>} location hints emitted by
 * {@code rf_test_runner_listener.py} back to a PSI location, so clicking a node
 * in the test tree jumps to the corresponding test/suite definition.
 *
 * <p>Registered via {@link RobotRunnerConsoleProperties#getTestLocator()}; the
 * platform combines it with its built-in {@code FileUrlProvider} locator.
 */
public class RobotTestLocator implements SMTestLocator {

    /** Scheme used by the Python listener's {@code locationHint} attribute. */
    public static final String PROTOCOL = "robot";

    @Override
    public @NotNull List<Location> getLocation(@NotNull String protocol,
                                               @NotNull String path,
                                               @NotNull Project project,
                                               @NotNull GlobalSearchScope scope) {
        if (!PROTOCOL.equals(protocol)) {
            return Collections.emptyList();
        }
        return ReadAction.compute(() -> {
            // path = "<absolute file path>#<1-based line>" — split off the line.
            String filePath = path;
            int line = 0;
            int hash = path.lastIndexOf('#');
            if (hash >= 0) {
                filePath = path.substring(0, hash);
                try {
                    line = Integer.parseInt(path.substring(hash + 1));
                } catch (NumberFormatException ignored) {
                    line = 0;
                }
            }

            VirtualFile virtualFile = LocalFileSystem.getInstance().findFileByPath(filePath);
            if (virtualFile == null) {
                return Collections.<Location>emptyList();
            }
            PsiFile psiFile = PsiManager.getInstance(project).findFile(virtualFile);
            if (psiFile == null) {
                return Collections.<Location>emptyList();
            }

            PsiElement target = psiFile;
            if (line > 0) {
                Document document = FileDocumentManager.getInstance().getDocument(virtualFile);
                if (document != null && line <= document.getLineCount()) {
                    int offset = document.getLineStartOffset(line - 1);
                    PsiElement leaf = psiFile.findElementAt(offset);
                    if (leaf != null) {
                        target = leaf;
                    }
                }
            }
            return Collections.<Location>singletonList(new PsiLocation<>(project, target));
        });
    }
}
