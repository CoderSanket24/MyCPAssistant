package com.github.codersanket24.mycpassistant.toolWindow

import com.github.codersanket24.mycpassistant.actions.CreateCPFileAction
import com.github.codersanket24.mycpassistant.model.ProblemMetadata
import com.github.codersanket24.mycpassistant.runner.CPTestRunner
import com.github.codersanket24.mycpassistant.runner.CopyCodeFormatter
import com.github.codersanket24.mycpassistant.runner.RunSummary
import com.github.codersanket24.mycpassistant.runner.TestCaseInput
import com.github.codersanket24.mycpassistant.runner.TestResult
import com.github.codersanket24.mycpassistant.server.CompanionServerService
import com.github.codersanket24.mycpassistant.settings.AppSettingsConfigurable
import com.github.codersanket24.mycpassistant.settings.AppSettingsState
import com.google.gson.Gson
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import javax.swing.Timer
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingConstants
import javax.swing.border.CompoundBorder
import javax.swing.event.AncestorEvent
import javax.swing.event.AncestorListener
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * CPH / KHelper–style test runner panel for the **"CP Tests"** right tool window.
 *
 * Features:
 * - Dynamic height text areas (no premature scrollbars)
 * - Auto-sync with the active editor tab and automatic load when reopening questions
 * - Single dedicated test directory (`.cptests/`) for all questions, keeping `src/` clean
 * - Automatic persistence of custom/edited test cases to disk
 * - Status pills and pass/fail summary badge
 */
class CPTestToolWindowPanel(private val project: Project) : JPanel(BorderLayout()), Disposable {

    private val log = thisLogger()

    // ── Status Colors ───────────────────────────────────────────────────────
    private val passColor    = JBColor(Color(38, 166, 91),   Color(80, 200, 120))
    private val failColor    = JBColor(Color(217, 30, 24),   Color(240, 80, 80))
    private val errorColor   = JBColor(Color(230, 126, 34),  Color(243, 156, 18))
    private val timeoutColor = JBColor(Color(180, 130, 0),   Color(241, 196, 15))

    private val passBorder   = JBColor(Color(38, 166, 91),   Color(60, 160, 90))
    private val failBorder   = JBColor(Color(217, 30, 24),   Color(200, 60, 60))
    private val errorBorder  = JBColor(Color(230, 126, 34),  Color(210, 110, 30))

    // ── State ──────────────────────────────────────────────────────────────
    private var currentFile: VirtualFile? = null
    private var currentMetadata: ProblemMetadata? = null
    private var activeRunHandle: CPTestRunner.RunHandle? = null
    private var runGeneration: Long = 0L
    private val cards = mutableListOf<TestCaseCard>()
    private val metaGson = Gson()

    // ── Header Widgets ─────────────────────────────────────────────────────
    private val problemLabel = JBLabel("No problem open").apply {
        font = font.deriveFont(Font.BOLD, 13f)
        horizontalAlignment = SwingConstants.LEFT
    }

    private val metadataLabel = JBLabel("").apply {
        font = font.deriveFont(Font.PLAIN, 11f)
        foreground = UIUtil.getContextHelpForeground()
        isVisible = false
    }

    private val openProblemLink = ActionLink("Open Problem ↗") {
        currentMetadata?.url?.takeIf { it.isNotBlank() }?.let { BrowserUtil.browse(it) }
    }.apply {
        font = font.deriveFont(Font.PLAIN, 11f)
        isVisible = false
    }

    private val statsBadge = PillLabel("").apply {
        font = font.deriveFont(Font.BOLD, 11f)
        isVisible = false
    }

    private val runStatusLabel = JBLabel("").apply {
        font = font.deriveFont(Font.ITALIC, 11f)
        foreground = UIUtil.getContextHelpForeground()
        isVisible = false
    }

    private val metaWrapRow = JPanel(
        WrapLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(4)) { innerWidthFor(10) }
    ).apply {
        isOpaque = false
        alignmentX = Component.LEFT_ALIGNMENT
        border = JBUI.Borders.emptyTop(4)
        isVisible = false
        add(statsBadge)
        add(runStatusLabel)
        add(metadataLabel)
        add(openProblemLink)
    }

    private val collapseAllButton = compactIconButton(
        icon = AllIcons.Actions.Collapseall,
        tooltip = "Collapse or expand all test cases",
        size = JBUI.size(28, 28),
        variant = ButtonVariant.FRAMED,
    ) { toggleCollapseAll() }.apply {
        isVisible = false
    }

    private val copyCodeButton = StyledButton(
        icon = AllIcons.Actions.Copy,
        tooltip = "Copy solution code to clipboard (Shift+Click: copy as public class Main)",
        variant = ButtonVariant.FRAMED,
        fixedSize = JBUI.size(28, 28),
        arcDp = 7,
    ).apply {
        isVisible = false
        addActionListener { e ->
            val shiftDown = (e.modifiers and ActionEvent.SHIFT_MASK) != 0
            copyActiveSolutionCode(toggleMainMode = shiftDown)
        }
    }

    private val serverStatusBadge = PillLabel("").apply {
        font = font.deriveFont(Font.PLAIN, 10.5f)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                project.service<CompanionServerService>().restart()
            }
        })
    }

    private var copyFeedbackTimer: Timer? = null
    private var lastLayoutWidth: Int = -1

    private val rerunFailedButton = StyledButton(
        text = "Failed",
        icon = AllIcons.Actions.Restart,
        tooltip = "Re-run failed, error, and timed-out test cases",
        variant = ButtonVariant.FRAMED,
        contentPadding = JBUI.insets(4, 9),
        arcDp = 7,
        gapDp = 5,
        minHeightDp = 28,
    ).apply {
        font = font.deriveFont(Font.PLAIN, 11f)
        isVisible = false
        addActionListener { onRunFailed() }
    }

    private val runAllButton = primaryActionButton(
        text = "Run All",
        icon = AllIcons.Actions.Execute,
        tooltip = "Compile and run all test cases",
    ) {
        if (activeRunHandle != null) onStopRun() else onRunAll()
    }.apply {
        font = font.deriveFont(Font.BOLD, 12f)
    }

    // ── Compilation Error Banner (shown once per failed compile) ───────────
    private val compileErrorArea = JBTextArea().apply {
        isEditable = false
        font = Font(Font.MONOSPACED, Font.PLAIN, 11)
        lineWrap = true
        wrapStyleWord = true
        foreground = failColor
        margin = JBUI.insets(4, 6)
    }

    private val compileErrorScroll = JBScrollPane(compileErrorArea).apply {
        border = BorderFactory.createLineBorder(failBorder, 1, true)
        preferredSize = Dimension(JBUI.scale(100), JBUI.scale(110))
        maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(140))
    }

    private val compileErrorBanner = JPanel(BorderLayout(4, 4)).apply {
        isVisible = false
        background = JBColor(Color(253, 237, 236), Color(62, 34, 34))
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, failBorder),
            JBUI.Borders.empty(6, 10)
        )

        val topRow = JPanel(BorderLayout()).apply {
            isOpaque = false
            val title = JBLabel("Compilation Error").apply {
                font = font.deriveFont(Font.BOLD, 12f)
                foreground = failColor
            }
            val closeBtn = compactIconButton(
                icon = AllIcons.Actions.Close,
                tooltip = "Dismiss compilation error",
                size = JBUI.size(24, 24),
                variant = ButtonVariant.BORDERLESS,
            ) { hideCompileError() }
            add(title, BorderLayout.WEST)
            add(closeBtn, BorderLayout.EAST)
        }
        add(topRow, BorderLayout.NORTH)
        add(compileErrorScroll, BorderLayout.CENTER)
    }

    // ── Center Deck (Onboarding Empty State <-> Test Cards) ───────────────
    private val centerCardLayout = CardLayout()
    private val centerDeck = JPanel(centerCardLayout)
    private var showingEmptyState = true

    // ── Cards Container (Scrollable) ───────────────────────────────────────
    private val cardsBox = ScrollableVerticalPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = UIUtil.getPanelBackground()
        border = JBUI.Borders.empty(6, 8, 8, 8)
    }

    private lateinit var headerPanel: JPanel
    private lateinit var footerPanel: JPanel
    private lateinit var cardsScrollPane: JBScrollPane

    // ── Init ───────────────────────────────────────────────────────────────

    init {
        val actionRow = JPanel(
            WrapLayout(FlowLayout.RIGHT, JBUI.scale(4), JBUI.scale(4)) { innerWidthFor(10) }
        ).apply {
            isOpaque = false
            add(collapseAllButton)
            add(copyCodeButton)
            add(rerunFailedButton)
            add(runAllButton)
        }
        val headerTopRow = ResponsiveSplitRow(
            left = problemLabel,
            right = actionRow,
            hGap = JBUI.scale(8),
            vGap = JBUI.scale(6),
            widthHintProvider = { innerWidthFor(10) },
        ).apply {
            alignmentX = Component.LEFT_ALIGNMENT
        }

        // Top Toolbar
        headerPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, JBColor.border()),
                JBUI.Borders.empty(8, 10)
            )
            background = UIUtil.getPanelBackground()
            add(headerTopRow)
            add(metaWrapRow)
        }

        val topStack = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(headerPanel)
            add(compileErrorBanner)
        }
        add(topStack, BorderLayout.NORTH)

        // Center: Empty State + Scrollable Cards
        cardsScrollPane = JBScrollPane(cardsBox).apply {
            border = BorderFactory.createEmptyBorder()
            verticalScrollBar.unitIncrement = 16
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        }
        centerDeck.add(buildEmptyStatePanel(), CARD_EMPTY)
        centerDeck.add(buildNoTestsPanel(), CARD_NO_TESTS)
        centerDeck.add(cardsScrollPane, CARD_TESTS)
        showCenterCard()
        add(centerDeck, BorderLayout.CENTER)

        // Footer: [Server Status] [Add Test Case] [Settings]
        val addBtn = primaryActionButton(
            text = "Add Test Case",
            icon = AllIcons.General.Add,
            tooltip = "Add a new blank test case",
        ) { addCard("", "") }.apply {
            font = font.deriveFont(Font.PLAIN, 12f)
        }
        val settingsBtn = compactIconButton(
            icon = AllIcons.General.Settings,
            tooltip = "Open Custom CP Companion Settings",
            size = JBUI.size(28, 28),
            variant = ButtonVariant.FRAMED,
        ) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, AppSettingsConfigurable::class.java)
        }
        footerPanel = ResponsiveFooterPanel(
            leftStatus = serverStatusBadge,
            centerAction = addBtn,
            rightAction = settingsBtn,
            hGap = JBUI.scale(8),
            vGap = JBUI.scale(6),
            widthHintProvider = { innerWidthFor(8) },
        ).apply {
            isOpaque = true
            background = UIUtil.getPanelBackground()
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, JBColor.border()),
                JBUI.Borders.empty(6, 8)
            )
        }
        add(footerPanel, BorderLayout.SOUTH)

        // Re-wrap headers, footer, and cards cleanly when sidebar width changes
        addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent?) {
                if (width != lastLayoutWidth) {
                    lastLayoutWidth = width
                    revalidateResponsiveRegions()
                }
            }
        })

        // Subscribe to listener status updates and initialize badge
        val serverService = project.service<CompanionServerService>()
        updateServerStatusBadge(serverService.getStatus())
        project.messageBus.connect(this).subscribe(
            CompanionServerService.SERVER_STATUS_TOPIC,
            CompanionServerService.ServerStatusListener { status ->
                updateServerStatusBadge(status)
            }
        )

        // 1. AncestorListener: loads/refreshes test cases automatically whenever panel is displayed
        addAncestorListener(object : AncestorListener {
            override fun ancestorAdded(event: AncestorEvent?) {
                refreshFromActiveEditor()
            }
            override fun ancestorRemoved(event: AncestorEvent?) {}
            override fun ancestorMoved(event: AncestorEvent?) {}
        })

        // 2. FileEditorManagerListener: loads test cases automatically when opening or switching tabs
        project.messageBus.connect(this).subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    event.newFile?.let { autoLoadIfSolution(it) }
                }

                override fun fileOpened(source: FileEditorManager, file: VirtualFile) {
                    autoLoadIfSolution(file)
                }
            }
        )

        // 3. Initial check on startup
        ApplicationManager.getApplication().invokeLater {
            refreshFromActiveEditor()
        }
    }

    override fun setBounds(x: Int, y: Int, width: Int, height: Int) {
        val widthChanged = width != this.width
        super.setBounds(x, y, width, height)
        if (widthChanged && width > 0) {
            lastLayoutWidth = width
            invalidateResponsiveTree()
        }
    }

    override fun dispose() {
        runGeneration++
        activeRunHandle?.cancel()
        activeRunHandle = null
        copyFeedbackTimer?.stop()
        copyFeedbackTimer = null
    }

    // ── Public API ─────────────────────────────────────────────────────────

    /**
     * Loads test cases from the dedicated testCasesDirectory (.cptests/) or sibling folder.
     */
    fun loadFromFile(sourceFile: VirtualFile, problemName: String) {
        runGeneration++
        activeRunHandle?.cancel()
        activeRunHandle = null
        setRunButtonIdle()

        currentFile = sourceFile
        problemLabel.text = problemName
        problemLabel.toolTipText = problemName
        statsBadge.isVisible = false
        runStatusLabel.isVisible = false
        rerunFailedButton.isVisible = false
        syncMetaRowVisibility()
        hideCompileError()

        cards.clear()

        val testDir   = resolveTestCasesDir(project, sourceFile)
        val parentDir = sourceFile.parent
        val base      = sourceFile.nameWithoutExtension

        currentMetadata = loadProblemMetadata(testDir, parentDir, base)
        updateMetadataHeader(currentMetadata)

        var n = 1
        while (true) {
            val inputFile = testDir?.findChild("${base}_input$n.txt")
                ?: parentDir?.findChild("${base}_input$n.txt")
                ?: break
            val outFile   = testDir?.findChild("${base}_output$n.txt")
                ?: parentDir?.findChild("${base}_output$n.txt")

            val inputText = try { VfsUtil.loadText(inputFile) } catch (_: Exception) { "" }
            val expText   = try { outFile?.let { VfsUtil.loadText(it) } ?: "" } catch (_: Exception) { "" }
            cards.add(TestCaseCard(n, inputText, expText))
            n++
        }

        if (cards.isEmpty()) {
            cards.add(TestCaseCard(1, "", ""))
        }

        rebuildCardsBox()
    }

    /** Updates cards with run results. Called on EDT after [CPTestRunner.runAll] or [CPTestRunner.runTests]. */
    fun showResults(results: List<TestResult>) {
        finishRunUi(RunSummary(results))
    }

    /** Refreshes the panel based on whatever file is currently active in the editor. */
    fun refreshFromActiveEditor() {
        val file = FileEditorManager.getInstance(project).selectedFiles.firstOrNull() ?: return
        autoLoadIfSolution(file)
    }

    /** Called by [com.github.codersanket24.mycpassistant.actions.RunCPTestsAction]. */
    fun onRunAllPublic() = onRunAll()

    /** Visible state helper (primarily for verification & tests). */
    fun isShowingEmptyState(): Boolean = showingEmptyState

    /** Returns true when at least one card exists and every card is collapsed. */
    fun areAllCardsCollapsed(): Boolean = cards.isNotEmpty() && cards.all { !it.isCardExpanded() }

    // ── Internal Helpers ───────────────────────────────────────────────────

    private fun autoLoadIfSolution(file: VirtualFile) {
        if (activeRunHandle != null) return
        if (file == currentFile && cards.isNotEmpty()) return
        val hasTestsOnDisk = hasTestCases(project, file)
        if (!hasTestsOnDisk && !isSolutionFile(project, file)) return
        loadFromFile(file, file.nameWithoutExtension)
    }

    private fun resolveActiveSolutionFile(): VirtualFile? =
        FileEditorManager.getInstance(project).selectedFiles.firstOrNull()
            ?.takeIf { isSolutionFile(project, it) }

    private fun resolveTargetSolutionFile(): VirtualFile? =
        resolveActiveSolutionFile()
            ?: currentFile
            ?: FileEditorManager.getInstance(project).selectedFiles.firstOrNull()

    private fun persistCardsToDisk(sourceFile: VirtualFile) {
        ApplicationManager.getApplication().runWriteAction {
            persistCardsToDiskInWriteAction(sourceFile)
        }
    }

    private fun persistCardsToDiskInWriteAction(sourceFile: VirtualFile) {
        try {
            val targetDir = resolveOrCreateTestCasesDir(project, sourceFile) ?: return
            val base      = sourceFile.nameWithoutExtension
            cards.forEachIndexed { i, card ->
                val n = i + 1
                val inpFile = targetDir.findChild("${base}_input$n.txt")
                    ?: targetDir.createChildData(this, "${base}_input$n.txt")
                val expFile = targetDir.findChild("${base}_output$n.txt")
                    ?: targetDir.createChildData(this, "${base}_output$n.txt")
                VfsUtil.saveText(inpFile, card.getInput())
                VfsUtil.saveText(expFile, card.getExpected())
            }
        } catch (ex: Exception) {
            log.warn("Failed to persist test cases to disk: ${ex.message}")
        }
    }

    private fun addCard(input: String, expected: String) {
        val file = currentFile ?: resolveActiveSolutionFile()
        if (file != null && file != currentFile) {
            currentFile = file
            problemLabel.text = file.nameWithoutExtension
            problemLabel.toolTipText = file.nameWithoutExtension
        }
        val idx  = cards.size + 1
        val card = TestCaseCard(idx, input, expected)
        cards.add(card)
        syncRunSummaryAfterCardMutation()
        rebuildCardsBox()
        file?.let { persistCardsToDisk(it) }
    }

    private fun removeCard(card: TestCaseCard) {
        val oldSize = cards.size
        if (!cards.remove(card)) return
        syncRunSummaryAfterCardMutation()
        rebuildCardsBox()

        currentFile?.let { file ->
            val testDir = resolveTestCasesDir(project, file)
            val base    = file.nameWithoutExtension
            ApplicationManager.getApplication().runWriteAction {
                try {
                    testDir?.findChild("${base}_input$oldSize.txt")?.delete(this)
                    testDir?.findChild("${base}_output$oldSize.txt")?.delete(this)
                    file.parent?.findChild("${base}_input$oldSize.txt")?.delete(this)
                    file.parent?.findChild("${base}_output$oldSize.txt")?.delete(this)
                    if (cards.isNotEmpty()) {
                        persistCardsToDiskInWriteAction(file)
                    }
                } catch (ex: Exception) {
                    log.warn("Failed to delete test files: ${ex.message}")
                }
            }
        }
    }

    private fun syncRunSummaryAfterCardMutation() {
        if (cards.isEmpty()) {
            statsBadge.isVisible = false
            rerunFailedButton.isVisible = false
            syncMetaRowVisibility()
            return
        }
        if (!statsBadge.isVisible && !rerunFailedButton.isVisible) return

        val totalCards = cards.size
        val passedCount = cards.count { it.lastStatus == TestResult.Status.PASS }
        val hasResults = cards.any { it.lastStatus != null }
        val hasFailures = cards.any {
            it.lastStatus == TestResult.Status.FAIL ||
                it.lastStatus == TestResult.Status.ERROR ||
                it.lastStatus == TestResult.Status.TIMEOUT ||
                it.lastStatus == TestResult.Status.STOPPED
        }
        if (!hasResults) {
            statsBadge.isVisible = false
            rerunFailedButton.isVisible = false
        } else {
            val badgeText = "$passedCount / $totalCards Passed"
            if (passedCount == totalCards) {
                statsBadge.applyStyle(badgeText, passColor, PillLabel.PASS_BG, passBorder)
            } else {
                statsBadge.applyStyle(badgeText, failColor, PillLabel.FAIL_BG, failBorder)
            }
            statsBadge.isVisible = true
            rerunFailedButton.isVisible = hasFailures
        }
        syncMetaRowVisibility()
    }

    private fun rebuildCardsBox() {
        cardsBox.removeAll()
        cards.forEachIndexed { i, card ->
            card.updateIndex(i + 1)
            cardsBox.add(card)
            cardsBox.add(Box.createVerticalStrut(10))
        }
        cardsBox.add(Box.createVerticalGlue())
        collapseAllButton.isVisible = cards.isNotEmpty()
        copyCodeButton.isVisible = currentFile != null || cards.isNotEmpty()
        updateCollapseAllButtonVisual()
        showCenterCard()
        invalidateContainerTree(cardsBox)
        cardsBox.revalidate()
        cardsBox.repaint()
    }

    private fun copyActiveSolutionCode(toggleMainMode: Boolean) {
        val file = resolveTargetSolutionFile() ?: return
        val raw = ApplicationManager.getApplication().runReadAction<String?> {
            FileDocumentManager.getInstance().getDocument(file)?.text
                ?: try { VfsUtil.loadText(file) } catch (_: Exception) { null }
        } ?: return

        val asMain = if (toggleMainMode) !AppSettingsState.getInstance().copyAsMain else AppSettingsState.getInstance().copyAsMain
        val formatted = CopyCodeFormatter.prepareForSubmission(raw, asMain, file.nameWithoutExtension)
        CopyPasteManager.getInstance().setContents(StringSelection(formatted))

        showTemporaryStatus(if (asMain) "Copied (Main)!" else "Copied!")
    }

    private fun showTemporaryStatus(message: String) {
        if (activeRunHandle != null) return
        runStatusLabel.text = message
        runStatusLabel.isVisible = true
        syncMetaRowVisibility()
        copyFeedbackTimer?.stop()
        copyFeedbackTimer = Timer(2200) {
            if (activeRunHandle == null && runStatusLabel.text == message) {
                runStatusLabel.isVisible = false
                syncMetaRowVisibility()
            }
        }.apply {
            isRepeats = false
            start()
        }
    }

    private fun updateServerStatusBadge(status: CompanionServerService.ServerStatus) {
        when {
            status.running -> {
                serverStatusBadge.applyStyle(
                    text = ":${status.port} Listening",
                    foreground = passColor,
                    background = PillLabel.PASS_BG,
                    border = PillLabel.PASS_BORDER,
                )
                serverStatusBadge.toolTipText = "Competitive Companion listener active on port ${status.port} (click to restart)"
            }
            status.errorMessage != null -> {
                serverStatusBadge.applyStyle(
                    text = ":${status.port} Busy",
                    foreground = errorColor,
                    background = PillLabel.ERROR_BG,
                    border = errorBorder,
                )
                serverStatusBadge.toolTipText = "Port ${status.port} conflict (${status.errorMessage}). Click to retry."
            }
            else -> {
                serverStatusBadge.applyStyle(
                    text = ":${status.port} Stopped",
                    foreground = JBColor.GRAY,
                    background = PillLabel.NEUTRAL_BG,
                    border = PillLabel.NEUTRAL_BORDER,
                )
                serverStatusBadge.toolTipText = "Listener stopped on port ${status.port}. Click to start."
            }
        }
        footerPanel.revalidate()
        footerPanel.repaint()
    }

    private fun innerWidthFor(horizontalMarginDp: Int): Int {
        val w = width
        if (w <= 0) return 0
        return (w - insets.left - insets.right - JBUI.scale(horizontalMarginDp * 2)).coerceAtLeast(1)
    }

    private fun syncMetaRowVisibility() {
        val visible = statsBadge.isVisible || runStatusLabel.isVisible || metadataLabel.isVisible || openProblemLink.isVisible
        if (metaWrapRow.isVisible != visible) {
            metaWrapRow.isVisible = visible
        }
        invalidateContainerTree(headerPanel)
        headerPanel.revalidate()
        headerPanel.repaint()
    }

    private fun invalidateResponsiveTree() {
        if (::headerPanel.isInitialized) invalidateContainerTree(headerPanel)
        if (::footerPanel.isInitialized) invalidateContainerTree(footerPanel)
        invalidateContainerTree(cardsBox)
    }

    private fun revalidateResponsiveRegions() {
        invalidateResponsiveTree()
        if (::headerPanel.isInitialized) headerPanel.revalidate()
        if (::footerPanel.isInitialized) footerPanel.revalidate()
        cardsBox.revalidate()
        revalidate()
        repaint()
    }

    private fun toggleCollapseAll() {
        if (cards.isEmpty()) return
        val shouldExpand = cards.all { !it.isCardExpanded() }
        cards.forEach { it.setExpanded(shouldExpand) }
        updateCollapseAllButtonVisual()
    }

    private fun updateCollapseAllButtonVisual() {
        val allCollapsed = cards.isNotEmpty() && cards.all { !it.isCardExpanded() }
        collapseAllButton.icon = if (allCollapsed) AllIcons.Actions.Expandall else AllIcons.Actions.Collapseall
        collapseAllButton.toolTipText = if (allCollapsed) "Expand all test cases" else "Collapse all test cases"
    }

    private fun showCenterCard() {
        val showOnboarding = currentFile == null && cards.isEmpty()
        showingEmptyState = showOnboarding
        val cardKey = when {
            showOnboarding -> CARD_EMPTY
            cards.isEmpty() -> CARD_NO_TESTS
            else -> CARD_TESTS
        }
        centerCardLayout.show(centerDeck, cardKey)
    }

    private fun buildNoTestsPanel(): JPanel {
        val inner = ScrollableVerticalPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = UIUtil.getPanelBackground()
            border = JBUI.Borders.empty(24, 16)
        }
        val title = JBLabel("No test cases", SwingConstants.CENTER).apply {
            font = font.deriveFont(Font.BOLD, 13f)
            foreground = UIUtil.getContextHelpForeground()
            alignmentX = Component.CENTER_ALIGNMENT
        }
        val hint = JBTextArea("Click + Add Test Case below to add a new test case.").apply {
            isEditable = false
            isFocusable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
            foreground = UIUtil.getContextHelpForeground()
            border = JBUI.Borders.empty()
            alignmentX = Component.CENTER_ALIGNMENT
            maximumSize = Dimension(JBUI.scale(300), Int.MAX_VALUE)
        }
        inner.add(Box.createVerticalGlue())
        inner.add(title)
        inner.add(Box.createVerticalStrut(JBUI.scale(6)))
        inner.add(hint)
        inner.add(Box.createVerticalGlue())
        return JPanel(BorderLayout()).apply {
            background = UIUtil.getPanelBackground()
            add(inner, BorderLayout.CENTER)
        }
    }

    private fun setRunButtonIdle() {
        runAllButton.text = "Run All"
        runAllButton.icon = AllIcons.Actions.Execute
        runAllButton.toolTipText = "Compile and run all test cases"
        runAllButton.isEnabled = true
    }

    private fun setRunButtonRunning() {
        runAllButton.text = "Stop"
        runAllButton.icon = AllIcons.Actions.Suspend
        runAllButton.toolTipText = "Stop the active test run"
        runAllButton.isEnabled = true
    }

    private fun buildEmptyStatePanel(): JPanel {
        val inner = ScrollableVerticalPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = UIUtil.getPanelBackground()
            border = JBUI.Borders.empty(20, 14)
        }

        val title = JBLabel("MyCPAssistant", AllIcons.Actions.Execute, SwingConstants.CENTER).apply {
            font = font.deriveFont(Font.BOLD, 15f)
            alignmentX = Component.CENTER_ALIGNMENT
        }
        val subtitle = JBLabel("Ready for Competitive Programming").apply {
            font = font.deriveFont(Font.PLAIN, 12f)
            foreground = UIUtil.getContextHelpForeground()
            alignmentX = Component.CENTER_ALIGNMENT
        }
        fun wrappingHint(text: String) = JBTextArea(text).apply {
            isEditable = false
            isFocusable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f)
            foreground = UIUtil.getLabelForeground()
            border = JBUI.Borders.empty()
            alignmentX = Component.CENTER_ALIGNMENT
            maximumSize = Dimension(JBUI.scale(340), Int.MAX_VALUE)
        }
        val hint1 = wrappingHint("1. Click Competitive Companion in your browser to parse a problem.")
        val hint2 = wrappingHint("2. Or open any Java file / click Create CP File to add custom tests.")

        val createBtn = primaryActionButton(
            text = "Create CP File",
            icon = AllIcons.General.Add,
            tooltip = "Create a new competitive programming solution file",
        ) { triggerCreateCpFileAction() }
        val settingsBtn = primaryActionButton(
            text = "Settings",
            icon = AllIcons.General.Settings,
            tooltip = "Open Custom CP Companion Settings",
        ) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, AppSettingsConfigurable::class.java)
        }
        val btnRow = JPanel(
            WrapLayout(FlowLayout.CENTER, JBUI.scale(8), JBUI.scale(6)) { innerWidthFor(14) }
        ).apply {
            isOpaque = false
            alignmentX = Component.CENTER_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(96))
            add(createBtn)
            add(settingsBtn)
        }

        inner.add(Box.createVerticalGlue())
        inner.add(title)
        inner.add(Box.createVerticalStrut(JBUI.scale(6)))
        inner.add(subtitle)
        inner.add(Box.createVerticalStrut(JBUI.scale(14)))
        inner.add(hint1)
        inner.add(Box.createVerticalStrut(JBUI.scale(6)))
        inner.add(hint2)
        inner.add(Box.createVerticalStrut(JBUI.scale(16)))
        inner.add(btnRow)
        inner.add(Box.createVerticalGlue())

        val emptyScroll = JBScrollPane(inner).apply {
            border = BorderFactory.createEmptyBorder()
            background = UIUtil.getPanelBackground()
            verticalScrollBar.unitIncrement = 16
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        }
        return JPanel(BorderLayout()).apply {
            background = UIUtil.getPanelBackground()
            add(emptyScroll, BorderLayout.CENTER)
        }
    }

    private fun triggerCreateCpFileAction() {
        CreateCPFileAction.promptAndCreate(project)
    }

    private fun onRunAll() {
        val file = resolveTargetSolutionFile() ?: run {
            problemLabel.text = "No file open in editor"
            return
        }

        val base = file.nameWithoutExtension

        if (file != currentFile) {
            loadFromFile(file, base)
        } else {
            currentFile = file
            problemLabel.text = base
            problemLabel.toolTipText = base
        }

        if (cards.isEmpty()) {
            showTemporaryStatus("No test cases to run")
            return
        }

        val targetCards = cards.toList()
        startExecution(file, targetCards)
    }

    private fun onRunFailed() {
        val file = resolveTargetSolutionFile() ?: return
        if (file != currentFile) {
            loadFromFile(file, file.nameWithoutExtension)
            onRunAll()
            return
        }

        val failedCards = cards.filter {
            it.lastStatus == TestResult.Status.FAIL ||
                it.lastStatus == TestResult.Status.ERROR ||
                it.lastStatus == TestResult.Status.TIMEOUT ||
                it.lastStatus == TestResult.Status.STOPPED
        }
        if (failedCards.isEmpty()) return
        startExecution(file, failedCards)
    }

    private fun onStopRun() {
        activeRunHandle?.cancel()
        runStatusLabel.text = "Stopping..."
        runAllButton.isEnabled = false
    }

    private fun startExecution(file: VirtualFile, targetCards: List<TestCaseCard>) {
        if (targetCards.isEmpty()) return

        activeRunHandle?.cancel()
        persistCardsToDisk(file)
        hideCompileError()

        val testCases = targetCards.map { TestCaseInput(it.cardIndex(), it.getInput(), it.getExpected()) }
        val timeoutMs = resolveRunTimeoutMs()

        setRunButtonRunning()
        rerunFailedButton.isVisible = false
        statsBadge.isVisible = false
        runStatusLabel.text = "Starting..."
        runStatusLabel.isVisible = true
        syncMetaRowVisibility()
        cards.forEach { it.setRunControlsEnabled(false) }
        targetCards.forEach { it.setRunning() }

        val gen = ++runGeneration
        lateinit var handle: CPTestRunner.RunHandle
        handle = CPTestRunner.runTests(
            project = project,
            sourceFile = file,
            testCases = testCases,
            timeoutMs = timeoutMs,
            onPhaseChange = { phase ->
                if (gen != runGeneration) return@runTests
                runStatusLabel.text = phase
                runStatusLabel.isVisible = true
            },
            onSingleComplete = { res ->
                if (gen != runGeneration) return@runTests
                cards.getOrNull(res.index - 1)?.showResult(res)
            },
            onCompileError = { errorMsg ->
                if (gen != runGeneration) return@runTests
                showCompileError(errorMsg)
            },
            onComplete = { summary ->
                if (gen != runGeneration) return@runTests
                finishRunUi(summary)
            },
        )
        if (gen == runGeneration) {
            activeRunHandle = handle
        } else {
            handle.cancel()
        }
    }

    private fun finishRunUi(summary: RunSummary) {
        activeRunHandle = null
        setRunButtonIdle()
        runStatusLabel.isVisible = false
        cards.forEach { it.setRunControlsEnabled(true) }

        if (summary.compileError != null) {
            showCompileError(summary.compileError)
            cards.forEach { it.clearRunningState() }
            statsBadge.applyStyle("Compile Error", failColor, PillLabel.FAIL_BG, failBorder)
            statsBadge.isVisible = true
            rerunFailedButton.isVisible = false
        } else {
            summary.results.forEach { r ->
                cards.getOrNull(r.index - 1)?.showResult(r)
            }
            val totalCards = cards.size
            val passedCount = cards.count { it.lastStatus == TestResult.Status.PASS }
            val hasFailures = cards.any {
                it.lastStatus == TestResult.Status.FAIL ||
                    it.lastStatus == TestResult.Status.ERROR ||
                    it.lastStatus == TestResult.Status.TIMEOUT ||
                    it.lastStatus == TestResult.Status.STOPPED
            }

            val badgeText = if (summary.cancelled) "Stopped ($passedCount / $totalCards)" else "$passedCount / $totalCards Passed"
            when {
                summary.cancelled -> statsBadge.applyStyle(badgeText, timeoutColor, PillLabel.TIMEOUT_BG, errorBorder)
                passedCount == totalCards && totalCards > 0 -> statsBadge.applyStyle(badgeText, passColor, PillLabel.PASS_BG, passBorder)
                else -> statsBadge.applyStyle(badgeText, failColor, PillLabel.FAIL_BG, failBorder)
            }
            statsBadge.isVisible = true
            rerunFailedButton.isVisible = hasFailures

            if (AppSettingsState.getInstance().autoCollapsePassed && totalCards > 1 && !summary.cancelled) {
                cards.forEach { card ->
                    if (card.lastStatus == TestResult.Status.PASS) {
                        card.setExpanded(false)
                    }
                }
                updateCollapseAllButtonVisual()
            }
        }

        syncMetaRowVisibility()
        revalidate()
        repaint()
    }

    private fun resolveRunTimeoutMs(): Long {
        val metaTimeout = currentMetadata?.timeLimit?.takeIf { it > 0 }
        return metaTimeout ?: AppSettingsState.getInstance().defaultTimeoutMs.takeIf { it > 0 }?.toLong()
            ?: CPTestRunner.TEST_TIMEOUT_MS.toLong()
    }

    private fun loadProblemMetadata(testDir: VirtualFile?, parentDir: VirtualFile?, base: String): ProblemMetadata? {
        val metaFile = testDir?.findChild("$base.meta.json")
            ?: parentDir?.findChild("$base.meta.json")
            ?: return null
        return try {
            val raw = VfsUtil.loadText(metaFile)
            metaGson.fromJson(raw, ProblemMetadata::class.java)
        } catch (_: Exception) {
            null
        }
    }

    private fun updateMetadataHeader(meta: ProblemMetadata?) {
        if (meta == null) {
            metadataLabel.isVisible = false
            openProblemLink.isVisible = false
            syncMetaRowVisibility()
            return
        }
        val parts = buildList {
            meta.group.takeIf { it.isNotBlank() && it != "Manual" }?.let { add(it) }
            if (meta.timeLimit > 0) add("${meta.timeLimit} ms")
            if (meta.memoryLimit > 0) add("${meta.memoryLimit} MB")
        }
        metadataLabel.text = parts.joinToString(" • ")
        metadataLabel.isVisible = parts.isNotEmpty()
        openProblemLink.isVisible = meta.url.isNotBlank()
        syncMetaRowVisibility()
    }

    private fun showCompileError(errorMsg: String) {
        compileErrorArea.text = errorMsg.trim()
        compileErrorArea.caretPosition = 0
        compileErrorBanner.isVisible = true
        revalidate()
        repaint()
    }

    private fun hideCompileError() {
        compileErrorBanner.isVisible = false
        compileErrorArea.text = ""
        revalidate()
        repaint()
    }

    // ── TestCaseCard ───────────────────────────────────────────────────────

    inner class TestCaseCard(
        private var index: Int,
        inputText: String,
        expectedText: String,
    ) : JPanel(BorderLayout()) {

        var lastStatus: TestResult.Status? = null
            private set
        private var expanded = true

        private val collapseBtn = compactIconButton(
            icon = AllIcons.General.ChevronDown,
            tooltip = "Collapse or expand test case",
            size = JBUI.size(24, 24),
            variant = ButtonVariant.BORDERLESS,
        ) {
            setExpanded(!expanded)
            updateCollapseAllButtonVisual()
        }

        private val titleLabel  = JBLabel("Test #$index").apply {
            font = font.deriveFont(Font.BOLD, 12f)
        }
        private val statusBadge = PillLabel("Not run").apply {
            font = font.deriveFont(Font.BOLD, 10.5f)
            foreground = JBColor.GRAY
        }
        private val timeLabel   = JBLabel("").apply {
            foreground = UIUtil.getContextHelpForeground()
            font       = font.deriveFont(10f)
        }
        private val runOneBtn   = compactIconButton(
            icon = AllIcons.Actions.Execute,
            tooltip = "Run only this test case",
            size = JBUI.size(28, 28),
            variant = ButtonVariant.FRAMED,
        ) { onRunSingle() }
        private val deleteBtn   = compactIconButton(
            icon = AllIcons.Actions.Close,
            tooltip = "Delete this test case",
            size = JBUI.size(28, 28),
            variant = ButtonVariant.BORDERLESS,
        ) { removeCard(this@TestCaseCard) }

        // Text Areas
        private val inputArea    = makeTextArea(inputText,    editable = true)
        private val expectedArea = makeTextArea(expectedText, editable = true)
        private val gotArea      = makeTextArea("",           editable = false)
        private val stderrArea   = makeTextArea("",           editable = false).apply {
            foreground = UIUtil.getContextHelpForeground()
        }

        private val inputScroll    = makeScrollPane(inputArea,    minLines = 2, maxLines = 8)
        private val expectedScroll = makeScrollPane(expectedArea, minLines = 2, maxLines = 8)
        private val gotScroll      = makeScrollPane(gotArea,      minLines = 2, maxLines = 10)
        private val stderrScroll   = makeScrollPane(stderrArea,   minLines = 1, maxLines = 6)

        private val copyInputBtn = compactIconButton(
            icon = AllIcons.Actions.Copy,
            tooltip = "Copy input to clipboard",
            size = JBUI.size(24, 24),
            variant = ButtonVariant.BORDERLESS,
        ) {
            CopyPasteManager.getInstance().setContents(StringSelection(inputArea.text))
        }

        private val gotHeaderLabel = sectionLabel("Output:")
        private val acceptOutputBtn = compactIconButton(
            icon = AllIcons.Actions.Checked,
            tooltip = "Use actual output as Expected",
            text = "Accept",
            variant = ButtonVariant.FRAMED,
        ) {
            expectedArea.text = gotArea.text
            currentFile?.let { persistCardsToDisk(it) }
        }.apply {
            font = font.deriveFont(Font.PLAIN, 10.5f)
            isVisible = false
        }

        private var lastResultExpected: String = ""

        private val diffBtn = compactIconButton(
            icon = AllIcons.Actions.Diff,
            tooltip = "Compare Expected vs Actual output side-by-side",
            text = "Diff",
            variant = ButtonVariant.FRAMED,
        ) {
            showSideBySideDiff(expectedArea.text.ifBlank { lastResultExpected }, gotArea.text)
        }.apply {
            font = font.deriveFont(Font.PLAIN, 10.5f)
            isVisible = false
        }

        private val gotPanel       = JPanel().apply {
            layout   = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            isVisible = false
            alignmentX = Component.LEFT_ALIGNMENT

            val rightBtns = HorizontalRowPanel(hGap = JBUI.scale(4), rightAligned = true).apply {
                add(acceptOutputBtn)
                add(diffBtn)
            }
            val gotHeaderRow = ResponsiveSplitRow(
                left = gotHeaderLabel,
                right = rightBtns,
                hGap = JBUI.scale(6),
                vGap = JBUI.scale(4),
                widthHintProvider = { cardInnerWidth() },
            ).apply {
                alignmentX = Component.LEFT_ALIGNMENT
            }
            add(gotHeaderRow)
            add(Box.createVerticalStrut(JBUI.scale(4)))
            add(gotScroll)
        }

        private val stderrPanel = JPanel().apply {
            layout   = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            isVisible = false
            alignmentX = Component.LEFT_ALIGNMENT

            add(Box.createVerticalStrut(6))
            add(sectionLabel("Debug (stderr):"))
            add(Box.createVerticalStrut(3))
            add(stderrScroll)
        }

        private val cardBodyPanel = JPanel().apply {
            layout   = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT

            val inputHeaderRow = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT
                add(sectionLabel("Input:"), BorderLayout.WEST)
                add(copyInputBtn, BorderLayout.EAST)
                maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
            }

            add(Box.createVerticalStrut(JBUI.scale(6)))
            add(inputHeaderRow)
            add(Box.createVerticalStrut(JBUI.scale(3)))
            add(inputScroll)
            add(Box.createVerticalStrut(JBUI.scale(8)))

            add(sectionLabel("Expected:"))
            add(Box.createVerticalStrut(JBUI.scale(3)))
            add(expectedScroll)
            add(Box.createVerticalStrut(JBUI.scale(4)))

            add(gotPanel)
            add(stderrPanel)
        }

        init {
            background = UIUtil.getPanelBackground()
            alignmentX = Component.LEFT_ALIGNMENT
            border     = CompoundBorder(
                BorderFactory.createLineBorder(JBColor.border(), 1, true),
                JBUI.Borders.empty(8, 10)
            )

            // Header Row: [▾] [Test #N] [Status Pill] ──── [Time] [▶] [✕]
            val left = HorizontalRowPanel(hGap = JBUI.scale(5), rightAligned = false).apply {
                add(collapseBtn)
                add(titleLabel)
                add(statusBadge)
            }
            val right = HorizontalRowPanel(hGap = JBUI.scale(4), rightAligned = true).apply {
                add(timeLabel)
                add(runOneBtn)
                add(deleteBtn)
            }
            val cardHeader = ResponsiveSplitRow(
                left = left,
                right = right,
                hGap = JBUI.scale(6),
                vGap = JBUI.scale(4),
                widthHintProvider = { cardInnerWidth() },
            ).apply {
                alignmentX = Component.LEFT_ALIGNMENT
                addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(e: MouseEvent) {
                        if (e.clickCount == 2) {
                            setExpanded(!expanded)
                            updateCollapseAllButtonVisual()
                        }
                    }
                })
            }

            // Root Stack
            val body = JPanel().apply {
                layout   = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT

                add(cardHeader)
                add(cardBodyPanel)
            }

            add(body, BorderLayout.CENTER)

            bindAutoHeight(inputArea, inputScroll, 2, 8)
            bindAutoHeight(expectedArea, expectedScroll, 2, 8)
        }

        private fun cardInnerWidth(): Int {
            val sbW = if (::cardsScrollPane.isInitialized && cardsScrollPane.verticalScrollBar.isVisible) {
                cardsScrollPane.verticalScrollBar.width
            } else {
                0
            }
            val panelW = this@CPTestToolWindowPanel.width
            val baseW = when {
                panelW > 0 -> (panelW - this@CPTestToolWindowPanel.insets.left - this@CPTestToolWindowPanel.insets.right - sbW)
                ::cardsScrollPane.isInitialized && cardsScrollPane.viewport.width > 0 -> cardsScrollPane.viewport.width
                else -> 0
            }
            if (baseW <= 0) return 0
            val boxIns = cardsBox.insets
            val cardIns = insets
            return (baseW - boxIns.left - boxIns.right - cardIns.left - cardIns.right).coerceAtLeast(1)
        }

        override fun getMinimumSize(): Dimension = Dimension(0, preferredSize.height)

        override fun getMaximumSize(): Dimension {
            return Dimension(Int.MAX_VALUE, preferredSize.height)
        }

        // ── Accessors & Helpers ─────────────────────────────────────────────
        fun cardIndex()      = index
        fun getInput()       = inputArea.text
        fun getExpected()    = expectedArea.text
        fun isCardExpanded() = expanded

        fun setExpanded(expand: Boolean) {
            expanded = expand
            cardBodyPanel.isVisible = expand
            collapseBtn.icon = if (expand) AllIcons.General.ChevronDown else AllIcons.General.ChevronRight
            revalidate()
            repaint()
            this@CPTestToolWindowPanel.revalidate()
            this@CPTestToolWindowPanel.repaint()
        }

        fun setRunControlsEnabled(enabled: Boolean) {
            runOneBtn.isEnabled = enabled
            deleteBtn.isEnabled = enabled
        }

        fun updateIndex(i: Int) {
            index = i
            titleLabel.text = "Test #$i"
        }

        fun reset(input: String, expected: String) {
            lastStatus        = null
            inputArea.text    = input
            expectedArea.text = expected
            gotArea.text      = ""
            stderrArea.text   = ""
            statusBadge.applyStyle("Not run", JBColor.GRAY, PillLabel.NEUTRAL_BG, PillLabel.NEUTRAL_BORDER)
            timeLabel.text    = ""
            gotPanel.isVisible = false
            diffBtn.isVisible  = false
            acceptOutputBtn.isVisible = false
            stderrPanel.isVisible = false
            setExpanded(true)
        }

        fun setRunning() {
            val runningColor = JBColor.namedColor("ProgressBar.progressColor", JBColor(Color(0, 120, 215), Color(80, 160, 240)))
            statusBadge.applyStyle("Running...", runningColor, PillLabel.RUNNING_BG, runningColor)
            timeLabel.text         = ""
            gotPanel.isVisible     = false
            diffBtn.isVisible      = false
            acceptOutputBtn.isVisible = false
            stderrPanel.isVisible  = false
            revalidate()
            repaint()
        }

        fun clearRunningState() {
            if (statusBadge.text.contains("Running")) {
                lastStatus = null
                statusBadge.applyStyle("Not run", JBColor.GRAY, PillLabel.NEUTRAL_BG, PillLabel.NEUTRAL_BORDER)
                gotPanel.isVisible = false
                diffBtn.isVisible = false
                acceptOutputBtn.isVisible = false
                stderrPanel.isVisible = false
            }
        }

        fun showResult(r: TestResult) {
            lastStatus = r.status
            lastResultExpected = r.expected
            when (r.status) {
                TestResult.Status.PASS -> {
                    statusBadge.applyStyle("Passed", passColor, PillLabel.PASS_BG, passBorder)
                    gotHeaderLabel.text    = "Output: Matches expected"
                    gotHeaderLabel.foreground = passColor
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(passBorder, 2, true),
                        JBUI.Borders.empty(2)
                    )
                }
                TestResult.Status.FAIL -> {
                    statusBadge.applyStyle("Failed", failColor, PillLabel.FAIL_BG, failBorder)
                    gotHeaderLabel.text    = "Output: Did not match"
                    gotHeaderLabel.foreground = failColor
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(failBorder, 2, true),
                        JBUI.Borders.empty(2)
                    )
                }
                TestResult.Status.ERROR -> {
                    statusBadge.applyStyle("Error", errorColor, PillLabel.ERROR_BG, errorBorder)
                    gotHeaderLabel.text    = "Error output:"
                    gotHeaderLabel.foreground = errorColor
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(errorBorder, 2, true),
                        JBUI.Borders.empty(2)
                    )
                }
                TestResult.Status.TIMEOUT -> {
                    statusBadge.applyStyle("TLE", timeoutColor, PillLabel.TIMEOUT_BG, errorBorder)
                    gotHeaderLabel.text    = "Output before timeout:"
                    gotHeaderLabel.foreground = timeoutColor
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(errorBorder, 2, true),
                        JBUI.Borders.empty(2)
                    )
                }
                TestResult.Status.STOPPED -> {
                    statusBadge.applyStyle("Stopped", JBColor.GRAY, PillLabel.NEUTRAL_BG, PillLabel.NEUTRAL_BORDER)
                    gotHeaderLabel.text    = "Output before stop:"
                    gotHeaderLabel.foreground = JBColor.GRAY
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(JBColor.border(), 1, true),
                        JBUI.Borders.empty(2)
                    )
                }
            }

            timeLabel.text = if (r.status == TestResult.Status.STOPPED && r.timeMs == 0L) "" else "${r.timeMs} ms"
            gotArea.text   = when (r.status) {
                TestResult.Status.ERROR -> buildString {
                    if (r.errorMsg.isNotBlank()) append(r.errorMsg.trim())
                    if (r.stderr.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(r.stderr.trim())
                    }
                    if (isEmpty()) append(r.got.trim())
                }
                TestResult.Status.TIMEOUT -> (r.errorMsg.takeIf { it.isNotBlank() } ?: r.got).trim()
                else -> r.got.trim()
            }

            diffBtn.isVisible = (r.status == TestResult.Status.FAIL || r.status == TestResult.Status.TIMEOUT) &&
                (expectedArea.text.isNotBlank() || r.expected.isNotBlank())
            acceptOutputBtn.isVisible = r.status == TestResult.Status.FAIL && gotArea.text.isNotBlank()

            updateScrollPaneHeight(gotArea, gotScroll, minLines = 2, maxLines = 10)
            gotPanel.isVisible = r.status != TestResult.Status.STOPPED || gotArea.text.isNotBlank()

            val showSeparateStderr = r.stderr.isNotBlank() && r.status != TestResult.Status.ERROR
            if (showSeparateStderr) {
                stderrArea.text = r.stderr.trim()
                updateScrollPaneHeight(stderrArea, stderrScroll, minLines = 1, maxLines = 6)
                stderrPanel.isVisible = true
            } else {
                stderrArea.text = ""
                stderrPanel.isVisible = false
            }

            if (r.status == TestResult.Status.FAIL || r.status == TestResult.Status.ERROR || r.status == TestResult.Status.TIMEOUT) {
                setExpanded(true)
            }

            this@CPTestToolWindowPanel.revalidate()
            this@CPTestToolWindowPanel.repaint()
        }

        private fun showSideBySideDiff(expected: String, actual: String) {
            val factory = DiffContentFactory.getInstance()
            val req = SimpleDiffRequest(
                "Test #$index — Expected vs Actual Output",
                factory.create(project, expected),
                factory.create(project, actual),
                "Expected Output",
                "Actual Output",
            )
            DiffManager.getInstance().showDiff(project, req)
        }

        private fun onRunSingle() {
            val file = resolveTargetSolutionFile() ?: return

            if (file != currentFile) {
                loadFromFile(file, file.nameWithoutExtension)
            } else {
                currentFile = file
                problemLabel.text = file.nameWithoutExtension
            }

            startExecution(file, listOf(this@TestCaseCard))
        }
    }

    // ── Shared UI Factories ────────────────────────────────────────────────

    private fun sectionLabel(text: String) = JBLabel(text).apply {
        font       = font.deriveFont(Font.BOLD, 11f)
        foreground = UIUtil.getContextHelpForeground()
        alignmentX = Component.LEFT_ALIGNMENT
    }

    private fun makeTextArea(text: String, editable: Boolean) = JBTextArea(text).apply {
        isEditable    = editable
        font          = Font(Font.MONOSPACED, Font.PLAIN, 12)
        lineWrap      = false
        wrapStyleWord = false
        margin        = JBUI.insets(4, 6)
    }

    private fun makeScrollPane(area: JBTextArea, minLines: Int, maxLines: Int): JBScrollPane {
        val scroll = JBScrollPane(area).apply {
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(JBColor.border(), 1, true),
                JBUI.Borders.empty(2)
            )
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED
            verticalScrollBarPolicy   = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
            alignmentX                = Component.LEFT_ALIGNMENT
        }
        updateScrollPaneHeight(area, scroll, minLines, maxLines)
        return scroll
    }

    private fun updateScrollPaneHeight(area: JBTextArea, scroll: JBScrollPane, minLines: Int, maxLines: Int) {
        val rawLines = area.text.lines().size.coerceAtLeast(1)
        val lineCount = rawLines.coerceIn(minLines, maxLines)
        val lineH = maxOf(JBUI.scale(16), area.getFontMetrics(area.font).height)
        val areaIns = area.insets
        val scrollIns = scroll.insets
        val totalVInsets = areaIns.top + areaIns.bottom + scrollIns.top + scrollIns.bottom
        val slack = if (rawLines <= maxLines) JBUI.scale(4) else JBUI.scale(2)
        val computedH = maxOf(
            lineH * lineCount + totalVInsets,
            if (rawLines <= maxLines) area.preferredSize.height + scrollIns.top + scrollIns.bottom else 0,
        ) + slack
        val minH = lineH * minLines + totalVInsets + JBUI.scale(2)
        scroll.preferredSize = Dimension(JBUI.scale(100), computedH)
        scroll.maximumSize   = Dimension(Int.MAX_VALUE, computedH)
        scroll.minimumSize   = Dimension(JBUI.scale(50), minH)
    }

    private fun bindAutoHeight(area: JBTextArea, scroll: JBScrollPane, minLines: Int, maxLines: Int) {
        area.document.addDocumentListener(object : DocumentListener {
            private fun update() {
                updateScrollPaneHeight(area, scroll, minLines, maxLines)
                this@CPTestToolWindowPanel.revalidate()
                this@CPTestToolWindowPanel.repaint()
            }
            override fun insertUpdate(e: DocumentEvent?) = update()
            override fun removeUpdate(e: DocumentEvent?) = update()
            override fun changedUpdate(e: DocumentEvent?) = update()
        })
    }

    companion object {
        private const val CARD_EMPTY = "EMPTY"
        private const val CARD_NO_TESTS = "NO_TESTS"
        private const val CARD_TESTS = "TESTS"

        private fun testCasesIoDir(project: Project): File? {
            val basePath = project.basePath ?: return null
            val testDirName = AppSettingsState.getInstance().testCasesDirectory.ifBlank { ".cptests" }
            return File(basePath, testDirName)
        }

        /**
         * Resolves the directory where test cases live.
         * Looks first in `testCasesDirectory` (.cptests/), then falls back to `sourceFile.parent`.
         */
        fun resolveTestCasesDir(project: Project, sourceFile: VirtualFile?): VirtualFile? {
            val testDir = testCasesIoDir(project) ?: return sourceFile?.parent
            // Avoid triggering a synchronous VFS refresh while inside a ReadAction (e.g. AnAction.update on BGT).
            val refresh = !ApplicationManager.getApplication().isReadAccessAllowed
            val vDir = VfsUtil.findFileByIoFile(testDir, refresh)
            return vDir ?: sourceFile?.parent
        }

        /**
         * Resolves or creates the dedicated testCasesDirectory (.cptests/).
         * Safe to call either inside an active write action or directly from the EDT.
         */
        fun resolveOrCreateTestCasesDir(project: Project, sourceFile: VirtualFile?): VirtualFile? {
            val testDir = testCasesIoDir(project) ?: return sourceFile?.parent
            val existing = VfsUtil.findFileByIoFile(testDir, false)
            if (existing != null && existing.isValid) return existing

            val normalizedPath = FileUtil.toSystemIndependentName(testDir.absolutePath)
            val app = ApplicationManager.getApplication()
            val created = if (app.isWriteAccessAllowed) {
                VfsUtil.createDirectoryIfMissing(normalizedPath)
            } else {
                var dir: VirtualFile? = null
                app.runWriteAction {
                    dir = VfsUtil.createDirectoryIfMissing(normalizedPath)
                }
                dir
            }
            return created ?: sourceFile?.parent
        }

        /**
         * Checks if a file has test cases either in the dedicated `.cptests/` directory or as sibling files.
         */
        fun hasTestCases(project: Project, sourceFile: VirtualFile): Boolean {
            val base = sourceFile.nameWithoutExtension
            val testDir = resolveTestCasesDir(project, sourceFile)
            if (testDir?.findChild("${base}_input1.txt") != null) return true
            return sourceFile.parent?.findChild("${base}_input1.txt") != null
        }

        /**
         * Returns true if [file] is a CP solution file (already has test cases or is a Java/configured source file
         * outside the test cases directory).
         */
        fun isSolutionFile(project: Project, file: VirtualFile): Boolean {
            if (file.isDirectory || !file.isValid) return false
            if (hasTestCases(project, file)) return true

            val testDir = testCasesIoDir(project)
            if (testDir != null) {
                val testDirPath = FileUtil.toSystemIndependentName(testDir.absolutePath).trimEnd('/') + "/"
                val filePath = FileUtil.toSystemIndependentName(file.path)
                if (filePath.startsWith(testDirPath)) return false
            }

            val configuredExt = AppSettingsState.getInstance().fileExtension.trim().removePrefix(".")
            val ext = file.extension ?: return false
            return ext.equals("java", ignoreCase = true) ||
                (configuredExt.isNotBlank() && ext.equals(configuredExt, ignoreCase = true))
        }
    }
}
