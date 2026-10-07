package com.github.nghiatm.robotframeworkplugin.ide.execution

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.RawCommandLineEditor
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.ComponentWithEmptyText
import javax.swing.JComponent
import javax.swing.JTextField

class RobotRunConfigurationEditor : SettingsEditor<RobotRunConfiguration>() {
    private val suitePathField =
        TextFieldWithBrowseButton().apply {
            addBrowseFolderListener(
                "Select Robot Suite File or Directory",
                null,
                null,
                FileChooserDescriptorFactory.createSingleFileOrFolderDescriptor(),
            )
        }

    private val testNameField =
        JTextField().apply {
            toolTipText = "Test name or pattern, e.g. 'My Test Case' or '*smoke*'. Leave empty to run all."
        }

    private val additionalArgsField =
        RawCommandLineEditor().apply {
            if (textField is ComponentWithEmptyText) {
                (textField as ComponentWithEmptyText).emptyText.text =
                    "Additional robot flags, e.g. --include smoke --dryrun"
            }
        }

    override fun resetEditorFrom(s: RobotRunConfiguration) {
        suitePathField.text = s.suitePath ?: ""
        testNameField.text = s.testName ?: ""
        additionalArgsField.text = s.additionalArgs ?: ""
    }

    override fun applyEditorTo(s: RobotRunConfiguration) {
        s.suitePath = suitePathField.text.trim()
        s.testName = testNameField.text.trim()
        s.additionalArgs = additionalArgsField.text.trim()
    }

    override fun createEditor(): JComponent {
        return panel {
            row("Suite &Path:") {
                cell(suitePathField).align(AlignX.FILL)
            }
            row("&Test Name:") {
                cell(testNameField).align(AlignX.FILL)
            }
            row("&Arguments:") {
                cell(additionalArgsField).align(AlignX.FILL)
            }
        }
    }
}
