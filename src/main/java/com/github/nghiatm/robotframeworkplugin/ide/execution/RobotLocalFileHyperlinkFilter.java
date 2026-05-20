package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.intellij.execution.filters.Filter;
import com.intellij.execution.filters.OpenFileHyperlinkInfo;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RobotLocalFileHyperlinkFilter implements Filter {

    private static final Pattern FILE_REFERENCE_PATTERN = Pattern.compile("(?<!https?://)([A-Za-z]:\\\\[^\\r\\n:]+\\.(?:robot|py|resource)|/[^\\r\\n:]+\\.(?:robot|py|resource)|\\.\\.?/[^\\r\\n:]+\\.(?:robot|py|resource))(?:\\:(\\d+))?(?:\\:(\\d+))?");

    private final Project project;

    public RobotLocalFileHyperlinkFilter(Project project) {
        this.project = project;
    }

    @Override
    public @Nullable Result applyFilter(@NotNull String line, int entireLength) {
        Matcher matcher = FILE_REFERENCE_PATTERN.matcher(line);
        List<ResultItem> items = new ArrayList<>();
        while (matcher.find()) {
            String rawPath = trimTrailingPunctuation(matcher.group(1));
            VirtualFile file = resolveFile(rawPath);
            if (file == null) {
                continue;
            }
            int lineNumber = parseLocationPart(matcher.group(2));
            int columnNumber = parseLocationPart(matcher.group(3));
            int highlightStartOffset = entireLength - line.length() + matcher.start(1);
            int highlightEndOffset = highlightStartOffset + rawPath.length();
            items.add(new ResultItem(highlightStartOffset, highlightEndOffset,
                    new OpenFileHyperlinkInfo(project, file, Math.max(lineNumber - 1, 0), Math.max(columnNumber - 1, 0))));
        }
        if (items.isEmpty()) {
            return null;
        }
        return new Result(items);
    }

    private int parseLocationPart(@Nullable String value) {
        if (StringUtils.isBlank(value)) {
            return 1;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    private @Nullable VirtualFile resolveFile(String path) {
        if (StringUtils.isBlank(path)) {
            return null;
        }
        String normalizedPath = path.replace('\\', '/');
        VirtualFile file = null;
        if (new File(path).isAbsolute()) {
            file = LocalFileSystem.getInstance().findFileByPath(normalizedPath);
            if (file == null) {
                file = LocalFileSystem.getInstance().refreshAndFindFileByPath(normalizedPath);
            }
            return file;
        }

        String basePath = project.getBasePath();
        if (StringUtils.isBlank(basePath)) {
            return null;
        }
        File relativeFile = new File(basePath, normalizedPath);
        file = LocalFileSystem.getInstance().findFileByPath(relativeFile.getPath().replace('\\', '/'));
        if (file == null) {
            file = LocalFileSystem.getInstance().refreshAndFindFileByPath(relativeFile.getPath().replace('\\', '/'));
        }
        return file;
    }

    private @NotNull String trimTrailingPunctuation(String value) {
        String result = value;
        while (!result.isEmpty()) {
            char last = result.charAt(result.length() - 1);
            if (last == ')' || last == ']' || last == ',' || last == '.') {
                result = result.substring(0, result.length() - 1);
                continue;
            }
            break;
        }
        return result;
    }
}
