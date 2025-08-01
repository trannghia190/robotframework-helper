package com.github.nghiatm.robotframeworkplugin.ide.config;

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.ComponentWithBrowseButton;
import com.intellij.openapi.ui.TextComponentAccessor;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.util.NlsSafe;
import com.intellij.ui.ToolbarDecorator;
import com.intellij.ui.table.JBTable;
import com.intellij.uiDesigner.core.GridConstraints;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableModel;
import java.awt.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * @author mrubino
 * @since 2014-06-26
 */
public class RobotConfiguration implements SearchableConfigurable, Configurable.NoScroll {

    private RobotOptionsProvider provider;

    private JPanel panel;
    private JCheckBox enableDebug;
    private JCheckBox allowTransitiveImports;
    private JCheckBox allowGlobalVariables;
    private JCheckBox capitalizeKeywords;
    private JCheckBox inlineVariableSearch;
    private JBTable execVariablesTable;
    private JTabbedPane tabbedPane1;
    private JCheckBox searchChildKeywords;
    private JCheckBox expandSuperSpaces;
    private JBTable replacementVariables;
    private JBTable paramTemplatesTbl;
    private TextFieldWithBrowseButton txtOutputDir;
    private JCheckBox enablePabotRunCheckBox;
    private JSpinner numberOfProcessesSpinner;
    private JCheckBox fullCapitalizeKeywords;
    private TextFieldWithBrowseButton txtPythonPath;
    private TextFieldWithBrowseButton resolveKWPaths;
    private JPanel paramTemplatePanel;
    private JPanel exeVarPanel;
    private JPanel libVarPanel;

    public RobotConfiguration() {
        this.provider = getOptionProvider();
    }

    @Nullable
    private RobotOptionsProvider getOptionProvider() {
        Project[] projects = ProjectManager.getInstance().getOpenProjects();
        if (projects.length > 0) {
            return RobotOptionsProvider.getInstance(projects[0]);
        } else {
            return null;
        }
    }

    @NotNull
    @Override
    public String getId() {
        return getHelpTopic();
    }

    @Nullable
    @Override
    public Runnable enableSearch(String s) {
        return null;
    }

    @Nls
    @Override
    public String getDisplayName() {
        return "Robot Options";
    }

    @NotNull
    @Override
    public String getHelpTopic() {
        return "reference.idesettings.robot";
    }

    @Nullable
    @Override
    public JComponent createComponent() {
        this.capitalizeKeywords.addActionListener(e -> fullCapitalizeKeywords.setEnabled(capitalizeKeywords.isSelected()));

        this.execVariablesTable = createTableWithToolbar(this.exeVarPanel);
        this.replacementVariables = createTableWithToolbar(this.libVarPanel);
        this.paramTemplatesTbl = createTableWithToolbar(this.paramTemplatePanel);

        this.txtPythonPath.addActionListener(new ComponentWithBrowseButton.BrowseFolderActionListener<>
                (null, null, this.txtPythonPath, null,
                        FileChooserDescriptorFactory.createSingleFolderDescriptor(), new TextComponentAccessor<JTextField>() {
                    @Override
                    public @NlsSafe String getText(JTextField component) {
                        return component.getText();
                    }

                    @Override
                    public void setText(JTextField component, @NlsSafe @NotNull String text) {
                        if(component.getText().isEmpty()){
                            component.setText(text.trim());
                        }else {
                            component.setText(component.getText().trim().concat(";").concat(text.trim()));
                        }
                    }
                }));

        this.txtOutputDir.addActionListener(new ComponentWithBrowseButton.BrowseFolderActionListener<>
                (null, null, this.txtOutputDir, null
                , FileChooserDescriptorFactory.createSingleFolderDescriptor(), new TextComponentAccessor<JTextField>() {
                    @Override
                    public @NlsSafe String getText(JTextField component) {
                        return component.getText();
                    }

                    @Override
                    public void setText(JTextField component, @NlsSafe @NotNull String text) {
                        component.setText(text.trim());
                    }
                }
                ));
        this.resolveKWPaths.addActionListener(new ComponentWithBrowseButton.BrowseFolderActionListener<>
                (null, null, this.resolveKWPaths, null
                , FileChooserDescriptorFactory.createSingleFolderDescriptor(), new TextComponentAccessor<JTextField>() {
                    @Override
                    public @NlsSafe String getText(JTextField component) {
                        return component.getText();
                    }
                    @Override
                    public void setText(JTextField component, @NlsSafe @NotNull String text) {
                        if(component.getText().isEmpty()){
                            component.setText(text.trim());
                        }else {
                            component.setText(component.getText().trim().concat(";").concat(text.trim()));
                        }
                    }
                }
                ));

        return this.panel;
    }
    private JBTable createTableWithToolbar(JPanel parentPanel){
        JBTable jbTable = new JBTable();
        jbTable.setEnabled(true);
        ToolbarDecorator toolbarDecorator = ToolbarDecorator.createDecorator(jbTable);
        toolbarDecorator.setAddAction(anActionButton -> ((DefaultTableModel)jbTable.getModel()).addRow(new String[]{"",""}));
        toolbarDecorator.setRemoveAction(anActionButton -> {
            DefaultTableModel model = (DefaultTableModel) jbTable.getModel();
            int selectedRow = jbTable.getSelectedRow();
            model.removeRow(selectedRow);
        });
        GridConstraints gridConstraints = new GridConstraints();
        gridConstraints.setFill(GridConstraints.FILL_HORIZONTAL);
        gridConstraints.setAnchor(GridConstraints.ANCHOR_NORTH);
        gridConstraints.myMinimumSize.setSize(new Dimension(200, 200));
        parentPanel.add(toolbarDecorator.createPanel(), gridConstraints);
        return jbTable;
    }

    @Override
    public boolean isModified() {
        if (provider != null) {
            return provider.isDebug() != this.enableDebug.isSelected() ||
                    provider.allowTransitiveImports() != this.allowTransitiveImports.isSelected() ||
                    provider.allowGlobalVariables() != this.allowGlobalVariables.isSelected() ||
                    provider.capitalizeKeywords() != this.capitalizeKeywords.isSelected() ||
                    provider.fullCapitalizeKeywords() != this.fullCapitalizeKeywords.isSelected() ||
                    provider.inlineVariableSearch() != this.inlineVariableSearch.isSelected()||
                    provider.getExecVariables().size() != this.execVariablesTable.getRowCount() || isVariablesChange(provider.getExecVariables(), this.execVariablesTable.getModel()) ||
                    provider.getReplacementVariables().size() != this.replacementVariables.getRowCount() || isVariablesChange(provider.getReplacementVariables(), this.replacementVariables.getModel()) ||
                    provider.getExecParamsTemplate().size() != this.paramTemplatesTbl.getRowCount() || isVariablesChange(provider.getExecParamsTemplate(), this.paramTemplatesTbl.getModel()) ||
                    provider.searchChildKeywords() != this.searchChildKeywords.isSelected() ||
                    provider.expandSuperSpaces() != this.expandSuperSpaces.isSelected() ||
                    !Objects.equals(provider.getOutputDir(), this.txtOutputDir.getText()) ||
                    provider.getIsEnablePabot() != this.enablePabotRunCheckBox.isSelected() ||
                    provider.getNumberOfPabotProcess() != this.numberOfProcessesSpinner.getValue() ||
                    !Objects.equals(provider.getPythonPath(), this.txtPythonPath.getText()) ||
                    !Objects.equals(provider.getAdditionalResolveImport(), this.resolveKWPaths.getText())
                    ;
        } else {
            return false;
        }
    }

    private boolean isVariablesChange(Map<String, String> providerVariables, TableModel tableModel){
        int index = 0;
        for(Map.Entry<String, String> entry : providerVariables.entrySet()){
            try {
                String pKey = entry.getKey();
                String pValue = entry.getValue();
                String tKey = (String) tableModel.getValueAt(index, 0);
                String tValue = (String) tableModel.getValueAt(index, 1);
                if(!pKey.equals(tKey) || !pValue.equals(tValue)){
                    return true;
                }
            }catch (Exception e){
                return true;
            }
            index++;
        }
        return false;
    }

    @Override
    public void apply() throws ConfigurationException {
        if (provider != null) {
            provider.setDebug(this.enableDebug.isSelected());
            provider.setTransitiveImports(this.allowTransitiveImports.isSelected());
            provider.setGlobalVariables(this.allowGlobalVariables.isSelected());
            provider.setCapitalizeKeywords(this.capitalizeKeywords.isSelected());
            provider.setFullCapitalizeKeywords(this.fullCapitalizeKeywords.isSelected());
            provider.setInlineVariableSearch(this.inlineVariableSearch.isSelected());
            provider.setSearchChildKeywords(this.searchChildKeywords.isSelected());
            provider.setOutputDir(this.txtOutputDir.getText().trim());
            provider.setPythonPath(this.txtPythonPath.getText().trim());
            provider.setAdditionalResolveImport(this.resolveKWPaths.getText().trim());
            provider.setExpandSuperSpaces(this.expandSuperSpaces.isSelected());

            provider.setIsEnablePabot(this.enablePabotRunCheckBox.isSelected());
            provider.setNumberOfPabotProcess((Integer) (this.numberOfProcessesSpinner.getModel()).getValue());

            provider.setExecVariables(getMapDataFromTable(this.execVariablesTable));
            provider.setReplacementVariables(getMapDataFromTable(this.replacementVariables));
            provider.setExecParamsTemplate(getMapDataFromTable(this.paramTemplatesTbl));
        }
    }

    @NotNull
    private Map<String, String> getMapDataFromTable(JTable table) {
        int rowCount = table.getRowCount();
        TableModel tableModel = table.getModel();
        Map<String, String> variables = new LinkedHashMap<>();
        for(int i=0; i<rowCount;i++) {
            String key = (String) tableModel.getValueAt(i, 0);
            String value = (String) tableModel.getValueAt(i, 1);
            if(key!= null && value!= null && !key.trim().isEmpty() && !value.trim().isEmpty())
                variables.put(key,  value);
        }
        return variables;
    }

    @Override
    public void reset() {
        if (provider != null) {
            this.enableDebug.setSelected(provider.isDebug());
            this.allowTransitiveImports.setSelected(provider.allowTransitiveImports());
            this.allowGlobalVariables.setSelected(provider.allowGlobalVariables());
            this.capitalizeKeywords.setSelected(provider.capitalizeKeywords());
            this.fullCapitalizeKeywords.setSelected(provider.fullCapitalizeKeywords());
            this.fullCapitalizeKeywords.setEnabled(provider.capitalizeKeywords());
            this.inlineVariableSearch.setSelected(provider.inlineVariableSearch());
            this.searchChildKeywords.setSelected(provider.searchChildKeywords());
            this.expandSuperSpaces.setSelected(provider.expandSuperSpaces());
            this.txtOutputDir.setText(provider.getOutputDir());
            this.txtPythonPath.setText(provider.getPythonPath());
            this.resolveKWPaths.setText(provider.getAdditionalResolveImport());

            this.execVariablesTable.setModel(createKVModelFromMap(provider.getExecVariables()));
            this.replacementVariables.setModel(createKVModelFromMap(provider.getReplacementVariables()));
            this.paramTemplatesTbl.setModel(createKVModelFromMap(provider.getExecParamsTemplate()));

            this.enablePabotRunCheckBox.setSelected(provider.getIsEnablePabot());
            int spinnerValue = 3;
            if(provider.getNumberOfPabotProcess()!=null && provider.getNumberOfPabotProcess() <= 5 && provider.getNumberOfPabotProcess() >= 1){
                spinnerValue = provider.getNumberOfPabotProcess();
            }
            SpinnerModel spinnerModel = new SpinnerNumberModel(spinnerValue, 1, 5, 1);
            this.numberOfProcessesSpinner.setModel(spinnerModel);
        }
    }

    @NotNull
    private DefaultTableModel createKVModelFromMap(Map<String, String> map) {
        DefaultTableModel defaultTableModel = new DefaultTableModel();
        defaultTableModel.addColumn("Key");
        defaultTableModel.addColumn("Value");
        for(Map.Entry<String, String> entry: map.entrySet()){
            String[] rowData = {entry.getKey(), entry.getValue()};
            defaultTableModel.addRow(rowData);
        }
        return defaultTableModel;
    }

    @Override
    public void disposeUIResources() {
    }
}
