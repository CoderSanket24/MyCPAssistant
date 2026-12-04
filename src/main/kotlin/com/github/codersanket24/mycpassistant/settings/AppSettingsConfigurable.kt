package com.github.codersanket24.mycpassistant.settings

import com.github.codersanket24.mycpassistant.server.CompanionServerService
import com.intellij.icons.AllIcons
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextBrowseFolderListener
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.nio.file.Paths
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.JTextArea
import javax.swing.SpinnerNumberModel

/**
 * Settings UI panel shown at **Settings › Tools › Custom CP Companion**.
 */
class AppSettingsConfigurable : Configurable {

    // ── Swing controls ─────────────────────────────────────────────────────

    private val outputDirField    = TextFieldWithBrowseButton()
    private val testCasesDirField = TextFieldWithBrowseButton()
    private val portSpinner       = JSpinner(SpinnerNumberModel(27121, 1024, 65535, 1))
    private val extensionCombo    = ComboBox(arrayOf(".java", ".kt", ".cpp")).apply {
        isEditable = true
    }

    private val timeoutSpinner     = JSpinner(SpinnerNumberModel(5000, 100, 60_000, 100))
    private val strictWhitespaceCb = JBCheckBox("Strict whitespace comparison (exact spacing & newlines)")
    private val floatTolField      = JBTextField(12).apply {
        emptyText.text = "Disabled (e.g. 1e-6)"
    }
    private val autoCollapseCb     = JBCheckBox("Auto-collapse passing cards when running multiple tests")
    private val copyAsMainCb       = JBCheckBox("Strip package & rename class to Main when copying solution")

    private val templateArea      = JTextArea(16, 60).apply {
        lineWrap      = true
        wrapStyleWord = true
        font          = Font(Font.MONOSPACED, Font.PLAIN, 12)
        tabSize       = 4
    }

    private var panel: JPanel? = null

    init {
        configureRelativeFolderBrowser(outputDirField, "Select Solution Output Directory")
        configureRelativeFolderBrowser(testCasesDirField, "Select Test Cases Directory")
    }

    // ── Configurable ───────────────────────────────────────────────────────

    override fun getDisplayName(): String = "Custom CP Companion"

    override fun createComponent(): JComponent {
        val scrollableTemplate = JBScrollPane(templateArea).apply {
            preferredSize = Dimension(600, 280)
        }

        val resetTemplateBtn = JButton("Reset to Default", AllIcons.Actions.Rollback).apply {
            toolTipText = "Restore the default Java competitive programming template"
            isFocusPainted = false
            margin = JBUI.insets(4, 10)
            addActionListener { templateArea.text = AppSettingsState.DEFAULT_TEMPLATE }
        }

        val templateHeader = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            val lbl = JBLabel("Code template (placeholders: \${PROBLEM_NAME}, \${DATE}, \${GROUP}, \${URL}, \${TIME_LIMIT}, \${MEMORY_LIMIT}):")
            add(lbl, BorderLayout.CENTER)
            add(resetTemplateBtn, BorderLayout.EAST)
        }

        val extHint = JBLabel("Note: built-in runner compiles Java (.java); templates support any extension.").apply {
            foreground = UIUtil.getContextHelpForeground()
            font = font.deriveFont(11f)
        }

        panel = FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel("Output directory (solutions, relative to project root):"), outputDirField, 1, false)
            .addLabeledComponent(JBLabel("Test cases directory (stores all test files in one place):"), testCasesDirField, 1, false)
            .addLabeledComponent(JBLabel("Listener port:"), portSpinner, 1, false)
            .addLabeledComponent(JBLabel("File extension (.java / .kt / .cpp):"), extensionCombo, 1, false)
            .addComponentToRightColumn(extHint)
            .addSeparator()
            .addLabeledComponent(JBLabel("Default test timeout (ms):"), timeoutSpinner, 1, false)
            .addLabeledComponent(JBLabel("Floating-point tolerance (optional):"), floatTolField, 1, false)
            .addComponent(strictWhitespaceCb)
            .addComponent(autoCollapseCb)
            .addComponent(copyAsMainCb)
            .addSeparator()
            .addComponent(templateHeader, 1)
            .addComponent(scrollableTemplate, 1)
            .addComponentFillVertically(JPanel(), 0)
            .panel

        reset()
        return panel!!
    }

    override fun isModified(): Boolean {
        val s = AppSettingsState.getInstance()
        return outputDirField.text.trim()    != s.outputDirectory     ||
               testCasesDirField.text.trim() != s.testCasesDirectory  ||
               (portSpinner.value as Int)    != s.listenerPort        ||
               selectedExtension()           != s.fileExtension       ||
               (timeoutSpinner.value as Int) != s.defaultTimeoutMs    ||
               strictWhitespaceCb.isSelected != s.strictWhitespace    ||
               floatTolField.text.trim()     != s.floatTolerance      ||
               autoCollapseCb.isSelected     != s.autoCollapsePassed  ||
               copyAsMainCb.isSelected       != s.copyAsMain          ||
               templateArea.text             != s.codeTemplate
    }

    override fun apply() {
        val tolRaw = floatTolField.text.trim()
        if (tolRaw.isNotEmpty()) {
            val parsed = tolRaw.toDoubleOrNull()
            if (parsed == null || !parsed.isFinite() || parsed <= 0.0) {
                throw ConfigurationException("Floating-point tolerance must be a positive number (e.g. 1e-6) or left blank.")
            }
        }

        val s = AppSettingsState.getInstance()
        val oldPort = s.listenerPort
        val newPort = portSpinner.value as Int

        s.outputDirectory    = outputDirField.text.trim().ifBlank { "." }
        s.testCasesDirectory = testCasesDirField.text.trim().ifBlank { ".cptests" }
        s.listenerPort       = newPort
        s.fileExtension      = selectedExtension().ifBlank { ".java" }.let { if (it.startsWith(".")) it else ".$it" }
        s.defaultTimeoutMs   = timeoutSpinner.value as Int
        s.strictWhitespace   = strictWhitespaceCb.isSelected
        s.floatTolerance     = tolRaw
        s.autoCollapsePassed = autoCollapseCb.isSelected
        s.copyAsMain         = copyAsMainCb.isSelected
        s.codeTemplate       = templateArea.text

        if (newPort != oldPort) {
            CompanionServerService.restartAllOpenProjects()
        }
    }

    override fun reset() {
        val s = AppSettingsState.getInstance()
        outputDirField.text            = s.outputDirectory
        testCasesDirField.text         = s.testCasesDirectory
        portSpinner.value              = s.listenerPort
        extensionCombo.selectedItem    = s.fileExtension
        timeoutSpinner.value           = s.defaultTimeoutMs
        strictWhitespaceCb.isSelected  = s.strictWhitespace
        floatTolField.text             = s.floatTolerance
        autoCollapseCb.isSelected      = s.autoCollapsePassed
        copyAsMainCb.isSelected        = s.copyAsMain
        templateArea.text              = s.codeTemplate
    }

    override fun disposeUIResources() {
        panel = null
    }

    private fun selectedExtension(): String =
        (extensionCombo.editor.item?.toString() ?: extensionCombo.selectedItem?.toString() ?: ".java").trim()

    private fun configureRelativeFolderBrowser(field: TextFieldWithBrowseButton, title: String) {
        val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle(title)
        field.addBrowseFolderListener(TextBrowseFolderListener(descriptor))
        field.textField.toolTipText = "Path relative to the project root (e.g. . or src or .cptests)"
        // Normalize chosen path to project-relative when user selects inside an open project
        val originalDoc = field.textField.document
        originalDoc.addDocumentListener(object : javax.swing.event.DocumentListener {
            private var updating = false
            private fun tryNormalize() {
                if (updating) return
                val raw = field.text
                val basePath = ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }?.basePath ?: return
                runCatching {
                    val base = Paths.get(basePath).normalize()
                    val selected = Paths.get(raw).normalize()
                    if (selected.isAbsolute && selected.startsWith(base)) {
                        val rel = base.relativize(selected).toString().replace('\\', '/').ifBlank { "." }
                        if (rel != raw) {
                            updating = true
                            javax.swing.SwingUtilities.invokeLater {
                                field.text = rel
                                updating = false
                            }
                        }
                    }
                }
            }
            override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = tryNormalize()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = tryNormalize()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = tryNormalize()
        })
    }
}
