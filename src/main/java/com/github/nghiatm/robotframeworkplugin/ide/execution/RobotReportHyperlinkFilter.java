package com.github.nghiatm.robotframeworkplugin.ide.execution;

import com.github.nghiatm.robotframeworkplugin.ide.config.RobotOptionsProvider;
import com.intellij.execution.filters.Filter;
import com.intellij.execution.filters.HyperlinkInfo;
import com.intellij.openapi.project.Project;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RobotReportHyperlinkFilter implements Filter {

    private static final Pattern REPORT_PATH_PATTERN = Pattern.compile("(?:Output|Log|Report):\\s*([A-Za-z]:\\\\[^\\r\\n]+|/[^\\r\\n]+|[^\\r\\n]+(?:log\\.html|report\\.html|output\\.xml))|([A-Za-z]:\\\\[^\\r\\n]+(?:log\\.html|report\\.html|output\\.xml)|/[^\\r\\n]+(?:log\\.html|report\\.html|output\\.xml))");
    private static final Pattern REPORT_FILE_PATTERN = Pattern.compile("(?:log\\.html|report\\.html|output\\.xml)");

    private final Project project;

    public RobotReportHyperlinkFilter(Project project) {
        this.project = project;
    }

    @Override
    public @Nullable Result applyFilter(@NotNull String line, int entireLength) {
        Matcher matcher = REPORT_PATH_PATTERN.matcher(line);
        List<ResultItem> items = new ArrayList<>();
        while (matcher.find()) {
            String match = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (match == null) {
                continue;
            }
            String candidate = normalizeCandidate(match);
            File file = resolvePath(candidate);
            if (file == null || !file.exists()) {
                continue;
            }
            int startInMatch = match.indexOf(candidate);
            int highlightStartOffset = entireLength - line.length() + matcher.start() + (matcher.group(1) != null ? matcher.group().indexOf(match) : 0) + startInMatch;
            int highlightEndOffset = highlightStartOffset + candidate.length();
            items.add(new ResultItem(highlightStartOffset, highlightEndOffset, new OpenInBrowserHyperlinkInfo(file)));
        }
        if (items.isEmpty()) {
            return null;
        }
        return new Result(items);
    }

    private @Nullable File resolvePath(String candidate) {
        if (StringUtils.isBlank(candidate)) {
            return null;
        }

        File absoluteFile = new File(candidate);
        if (absoluteFile.isAbsolute()) {
            return absoluteFile;
        }

        File projectFile = resolveFromProjectBase(candidate);
        if (projectFile != null && projectFile.exists()) {
            return projectFile;
        }

        String outputDir = RobotOptionsProvider.getInstance().getOutputDir();
        if (StringUtils.isNotBlank(outputDir)) {
            File outputDirFile = resolveFromProjectBase(outputDir);
            if (outputDirFile != null) {
                File outputFile = new File(outputDirFile, candidate);
                if (outputFile.exists()) {
                    return outputFile;
                }
            }
        }

        return projectFile;
    }

    private @Nullable File resolveFromProjectBase(String relativePath) {
        String basePath = project.getBasePath();
        if (StringUtils.isBlank(basePath)) {
            return null;
        }
        return new File(basePath, relativePath);
    }

    private @Nullable String normalizeCandidate(String text) {
        Matcher matcher = REPORT_FILE_PATTERN.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        String candidate = text.substring(0, matcher.end()).trim();
        while (!candidate.isEmpty()) {
            char first = candidate.charAt(0);
            if (first == '"' || first == '\'' || first == '(' || first == '[') {
                candidate = candidate.substring(1).trim();
                continue;
            }
            break;
        }
        while (!candidate.isEmpty()) {
            char last = candidate.charAt(candidate.length() - 1);
            if (last == '"' || last == '\'' || last == ')' || last == ']' || last == '.' || last == ',') {
                candidate = candidate.substring(0, candidate.length() - 1).trim();
                continue;
            }
            break;
        }
        return candidate;
    }

    private static class OpenInBrowserHyperlinkInfo implements HyperlinkInfo {
        private final File file;

        private OpenInBrowserHyperlinkInfo(File file) {
            this.file = file;
        }

        @Override
        public void navigate(@NotNull Project project) {
            if (!file.exists() || !Desktop.isDesktopSupported()) {
                return;
            }
            try {
                Desktop.getDesktop().browse(file.toURI());
            } catch (IOException ignored) {
            }
        }
    }
}
