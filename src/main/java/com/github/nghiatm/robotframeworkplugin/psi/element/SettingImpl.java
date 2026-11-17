package com.github.nghiatm.robotframeworkplugin.psi.element;

import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * @author mrubino
 */
public class SettingImpl extends RobotPsiElementBase implements Setting {

    private static final String SUITE_TEARDOWN = "Suite Teardown";
    private static final String TEST_TEARDOWN = "Test Teardown";
    /** Prefix marking a tag removal, as in {@code [Tags]    -smoke}. */
    private static final String TAG_REMOVAL_PREFIX = "-";

    private SettingType type;
    private List<Argument> value;

    public SettingImpl(@NotNull final ASTNode node) {
        super(node);
    }

    @NotNull
    @Override
    public SettingType getType() {
        if (this.type == null) {
            this.type = SettingType.getType(getName());
        }
        return this.type;
    }

    @NotNull
    @Override
    public List<Argument> getValue() {
        if (this.value == null) {
            List<Argument> results = new ArrayList<>();
            for (PsiElement child : getChildren()) {
                if (child instanceof Argument) {
                    results.add((Argument) child);
                }
            }
            this.value = results;
        }
        return this.value;
    }

    @NotNull
    @Override
    public List<String> getValueTexts() {
        List<String> results = new ArrayList<>();
        for (Argument argument : getValue()) {
            String text = argument.getPresentableText();
            if (text != null && !text.isEmpty()) {
                results.add(text);
            }
        }
        return results;
    }

    @Nullable
    @Override
    public String getSuiteName() {
        if (getType() != SettingType.NAME) {
            return null;
        }
        List<String> texts = getValueTexts();
        return texts.isEmpty() ? null : texts.get(0);
    }

    @NotNull
    @Override
    public List<String> getTags() {
        if (!getType().isTagValued()) {
            return Collections.emptyList();
        }
        List<String> results = new ArrayList<>();
        for (String text : getValueTexts()) {
            // Robot Framework treats every value cell as one tag; a leading "-"
            // marks the removal of that tag (the "-tag syntax", new in RF 7.0).
            String tag = text.trim();
            if (tag.startsWith(TAG_REMOVAL_PREFIX)) {
                tag = tag.substring(1);
            }
            if (!tag.isEmpty()) {
                results.add(tag);
            }
        }
        return results;
    }

    @NotNull
    @Override
    public Map<String, String> getMetadata() {
        if (getType() != SettingType.METADATA) {
            return Collections.emptyMap();
        }
        List<String> texts = getValueTexts();
        if (texts.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> results = new LinkedHashMap<>();
        // The first cell is the metadata name, the remaining cells form its value.
        String name = texts.get(0);
        StringBuilder value = new StringBuilder();
        for (int i = 1; i < texts.size(); i++) {
            if (value.length() > 0) {
                value.append(' ');
            }
            value.append(texts.get(i));
        }
        results.put(name, value.toString());
        return results;
    }

    @Override
    public boolean isSuiteTeardown() {
        // TODO: better OO
        return SUITE_TEARDOWN.equalsIgnoreCase(getPresentableText());
    }

    @Override
    public boolean isTestTeardown() {
        // TODO: better OO
        return TEST_TEARDOWN.equalsIgnoreCase(getPresentableText());
    }
}
