package com.github.codersanket24.mycpassistant.toolWindow

import com.github.codersanket24.mycpassistant.model.ProblemMetadata
import com.github.codersanket24.mycpassistant.runner.CPTestRunner
import com.github.codersanket24.mycpassistant.runner.RunSummary
import com.github.codersanket24.mycpassistant.runner.TestCaseInput
import com.github.codersanket24.mycpassistant.runner.TestResult
import com.github.codersanket24.mycpassistant.settings.AppSettingsState
import com.google.gson.Gson
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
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
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Insets
import java.io.File
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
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

    private val statsBadge = JBLabel("").apply {
        font = font.deriveFont(Font.BOLD, 11f)
        border = JBUI.Borders.empty(2, 6)
        isVisible = false
    }

    private val runStatusLabel = JBLabel("").apply {
        font = font.deriveFont(Font.ITALIC, 11f)
        foreground = UIUtil.getContextHelpForeground()
        isVisible = false
    }

    private val rerunFailedButton = JButton("↻ Failed").apply {
        font = font.deriveFont(Font.PLAIN, 11f)
        margin = Insets(4, 8, 4, 8)
        toolTipText = "Re-run failed, error, and timed-out test cases"
        isVisible = false
        addActionListener { onRunFailed() }
    }

    private val runAllButton = JButton("▶ Run All").apply {
        font = font.deriveFont(Font.BOLD, 12f)
        margin = Insets(4, 10, 4, 10)
        toolTipText = "Compile and run all test cases"
        addActionListener {
            if (activeRunHandle != null) onStopRun() else onRunAll()
        }
    }

    // ── Compilation Error Banner (shown once per failed compile) ───────────
    private val compileErrorArea = JBTextArea().apply {
        isEditable = false
        font = Font(Font.MONOSPACED, Font.PLAIN, 11)
        lineWrap = true
        wrapStyleWord = true
        foreground = failColor
        margin = Insets(4, 6, 4, 6)
    }

    private val compileErrorScroll = JBScrollPane(compileErrorArea).apply {
        border = BorderFactory.createLineBorder(failBorder, 1, true)
        preferredSize = Dimension(100, 110)
        maximumSize = Dimension(Int.MAX_VALUE, 140)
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
            val closeBtn = JButton("✕").apply {
                preferredSize = Dimension(22, 20)
                margin = Insets(0, 0, 0, 0)
                toolTipText = "Dismiss compilation error"
                isContentAreaFilled = false
                addActionListener { hideCompileError() }
            }
            add(title, BorderLayout.WEST)
            add(closeBtn, BorderLayout.EAST)
        }
        add(topRow, BorderLayout.NORTH)
        add(compileErrorScroll, BorderLayout.CENTER)
    }

    // ── Cards Container (Scrollable) ───────────────────────────────────────
    private val cardsBox = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = UIUtil.getPanelBackground()
        border = JBUI.Borders.empty(6, 8, 8, 8)
    }

    // ── Init ───────────────────────────────────────────────────────────────

    init {
        // Top Toolbar
        val header = JPanel(BorderLayout(8, 4)).apply {
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, JBColor.border()),
                JBUI.Borders.empty(8, 10)
            )
            background = UIUtil.getPanelBackground()

            val titleRow = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
                isOpaque = false
                add(problemLabel)
                add(statsBadge)
                add(runStatusLabel)
            }
            val metaRow = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
                isOpaque = false
                add(metadataLabel)
                add(openProblemLink)
            }
            val leftCol = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                add(titleRow)
                add(metaRow)
            }
            val actionRow = JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
                isOpaque = false
                add(rerunFailedButton)
                add(runAllButton)
            }
            add(leftCol, BorderLayout.CENTER)
            add(actionRow, BorderLayout.EAST)
        }

        val topStack = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(header)
            add(compileErrorBanner)
        }
        add(topStack, BorderLayout.NORTH)

        // Center: Scrollable Cards
        val scrollPane = JBScrollPane(cardsBox).apply {
            border = BorderFactory.createEmptyBorder()
            verticalScrollBar.unitIncrement = 16
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        }
        add(scrollPane, BorderLayout.CENTER)

        // Footer: "+ Add Test Case"
        val footer = JPanel(FlowLayout(FlowLayout.CENTER, 0, 6)).apply {
            background = UIUtil.getPanelBackground()
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, JBColor.border()),
                JBUI.Borders.empty(4)
            )
            val addBtn = JButton("＋ Add Test Case").apply {
                font = font.deriveFont(Font.PLAIN, 12f)
                margin = Insets(4, 12, 4, 12)
                toolTipText = "Add a new blank test case"
                addActionListener { addCard("", "") }
            }
            add(addBtn)
        }
        add(footer, BorderLayout.SOUTH)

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

    override fun dispose() {
        runGeneration++
        activeRunHandle?.cancel()
        activeRunHandle = null
    }

    // ── Public API ─────────────────────────────────────────────────────────

    /**
     * Loads test cases from the dedicated testCasesDirectory (.cptests/) or sibling folder.
     */
    fun loadFromFile(sourceFile: VirtualFile, problemName: String) {
        runGeneration++
        activeRunHandle?.cancel()
        activeRunHandle = null
        runAllButton.text = "▶ Run All"
        runAllButton.toolTipText = "Compile and run all test cases"
        runAllButton.isEnabled = true

        currentFile = sourceFile
        problemLabel.text = problemName
        statsBadge.isVisible = false
        runStatusLabel.isVisible = false
        rerunFailedButton.isVisible = false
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

    // ── Internal Helpers ───────────────────────────────────────────────────

    private fun autoLoadIfSolution(file: VirtualFile) {
        val hasTestsOnDisk = hasTestCases(project, file)
        if (file == currentFile && cards.isNotEmpty()) {
            val hasLocalContent = cards.size > 1 || cards.any { it.getInput().isNotBlank() || it.getExpected().isNotBlank() }
            if (hasLocalContent || !hasTestsOnDisk) return
        }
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
        }
        val idx  = cards.size + 1
        val card = TestCaseCard(idx, input, expected)
        cards.add(card)
        rebuildCardsBox()
        file?.let { persistCardsToDisk(it) }
    }

    private fun removeCard(card: TestCaseCard) {
        val oldSize = cards.size
        if (cards.size <= 1) {
            card.reset("", "")
            currentFile?.takeIf { hasTestCases(project, it) }?.let { persistCardsToDisk(it) }
            return
        }
        cards.remove(card)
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
                    persistCardsToDiskInWriteAction(file)
                } catch (ex: Exception) {
                    log.warn("Failed to delete test files: ${ex.message}")
                }
            }
        }
    }

    private fun rebuildCardsBox() {
        cardsBox.removeAll()
        cards.forEachIndexed { i, card ->
            card.updateIndex(i + 1)
            cardsBox.add(card)
            cardsBox.add(Box.createVerticalStrut(10))
        }
        cardsBox.add(Box.createVerticalGlue())
        cardsBox.revalidate()
        cardsBox.repaint()
    }

    private fun onRunAll() {
        val file = resolveTargetSolutionFile() ?: run {
            problemLabel.text = "No file open in editor"
            return
        }

        val base = file.nameWithoutExtension

        if (cards.isEmpty() || file != currentFile) {
            loadFromFile(file, base)
        } else {
            currentFile = file
            problemLabel.text = base
        }

        if (cards.isEmpty()) {
            problemLabel.text = "No tests found for '$base'"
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

        runAllButton.text = "■ Stop"
        runAllButton.toolTipText = "Stop the active test run"
        runAllButton.isEnabled = true
        rerunFailedButton.isVisible = false
        statsBadge.isVisible = false
        runStatusLabel.text = "Starting..."
        runStatusLabel.isVisible = true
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
        runAllButton.text = "▶ Run All"
        runAllButton.toolTipText = "Compile and run all test cases"
        runAllButton.isEnabled = true
        runStatusLabel.isVisible = false
        cards.forEach { it.setRunControlsEnabled(true) }

        if (summary.compileError != null) {
            showCompileError(summary.compileError)
            cards.forEach { it.clearRunningState() }
            statsBadge.text = "Compile Error"
            statsBadge.foreground = failColor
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

            statsBadge.text = if (summary.cancelled) "Stopped ($passedCount / $totalCards)" else "$passedCount / $totalCards Passed"
            statsBadge.foreground = when {
                summary.cancelled -> timeoutColor
                passedCount == totalCards && totalCards > 0 -> passColor
                else -> failColor
            }
            statsBadge.isVisible = true
            rerunFailedButton.isVisible = hasFailures
        }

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

        private val titleLabel  = JBLabel("Test #$index").apply {
            font = font.deriveFont(Font.BOLD, 12f)
        }
        private val statusBadge = JBLabel("● Not run").apply {
            font = font.deriveFont(Font.PLAIN, 11f)
            foreground = JBColor.GRAY
        }
        private val timeLabel   = JBLabel("").apply {
            foreground = UIUtil.getContextHelpForeground()
            font       = font.deriveFont(10f)
        }
        private val runOneBtn   = JButton("▶").apply {
            preferredSize = Dimension(32, 22)
            margin        = Insets(0, 0, 0, 0)
            toolTipText   = "Run only this test case"
            addActionListener { onRunSingle() }
        }
        private val deleteBtn   = JButton("✕").apply {
            preferredSize = Dimension(24, 22)
            margin        = Insets(0, 0, 0, 0)
            toolTipText   = "Delete this test case"
            foreground    = JBColor.GRAY
            addActionListener { removeCard(this@TestCaseCard) }
        }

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

        private val gotHeaderLabel = sectionLabel("Output:")
        private val gotPanel       = JPanel().apply {
            layout   = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            isVisible = false
            alignmentX = Component.LEFT_ALIGNMENT

            add(gotHeaderLabel)
            add(Box.createVerticalStrut(3))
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

        init {
            background = UIUtil.getPanelBackground()
            alignmentX = Component.LEFT_ALIGNMENT
            border     = CompoundBorder(
                BorderFactory.createLineBorder(JBColor.border(), 1, true),
                JBUI.Borders.empty(8, 10)
            )

            // Header Row: [Test #N] [Status Badge] ──── [Time] [▶] [✕]
            val cardHeader = JPanel(BorderLayout()).apply {
                isOpaque   = false
                alignmentX = Component.LEFT_ALIGNMENT

                val left = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
                    isOpaque = false
                    add(titleLabel)
                    add(statusBadge)
                }
                val right = JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
                    isOpaque = false
                    add(timeLabel)
                    add(runOneBtn)
                    add(deleteBtn)
                }
                add(left,  BorderLayout.WEST)
                add(right, BorderLayout.EAST)
            }

            // Body Column
            val body = JPanel().apply {
                layout   = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT

                add(cardHeader)
                add(Box.createVerticalStrut(8))

                add(sectionLabel("Input:"))
                add(Box.createVerticalStrut(3))
                add(inputScroll)
                add(Box.createVerticalStrut(8))

                add(sectionLabel("Expected:"))
                add(Box.createVerticalStrut(3))
                add(expectedScroll)
                add(Box.createVerticalStrut(8))

                add(gotPanel)
                add(stderrPanel)
            }

            add(body, BorderLayout.CENTER)

            bindAutoHeight(inputArea, inputScroll, 2, 8)
            bindAutoHeight(expectedArea, expectedScroll, 2, 8)
        }

        override fun getMaximumSize(): Dimension {
            return Dimension(Int.MAX_VALUE, preferredSize.height)
        }

        // ── Accessors & Helpers ─────────────────────────────────────────────
        fun cardIndex()   = index
        fun getInput()    = inputArea.text
        fun getExpected() = expectedArea.text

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
            statusBadge.text  = "● Not run"
            statusBadge.foreground = JBColor.GRAY
            timeLabel.text    = ""
            gotPanel.isVisible = false
            stderrPanel.isVisible = false
            revalidate()
            repaint()
        }

        fun setRunning() {
            statusBadge.text       = "⟳ Running..."
            statusBadge.foreground = JBColor.namedColor("ProgressBar.progressColor", JBColor(Color(0, 120, 215), Color(80, 160, 240)))
            timeLabel.text         = ""
            gotPanel.isVisible     = false
            stderrPanel.isVisible  = false
            revalidate()
            repaint()
        }

        fun clearRunningState() {
            if (statusBadge.text.contains("Running")) {
                lastStatus = null
                statusBadge.text = "● Not run"
                statusBadge.foreground = JBColor.GRAY
                gotPanel.isVisible = false
                stderrPanel.isVisible = false
            }
        }

        fun showResult(r: TestResult) {
            lastStatus = r.status
            when (r.status) {
                TestResult.Status.PASS -> {
                    statusBadge.text       = "✓ Passed"
                    statusBadge.foreground = passColor
                    gotHeaderLabel.text    = "Output: ✓ Matches expected"
                    gotHeaderLabel.foreground = passColor
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(passBorder, 2, true),
                        JBUI.Borders.empty(2)
                    )
                }
                TestResult.Status.FAIL -> {
                    statusBadge.text       = "✗ Failed"
                    statusBadge.foreground = failColor
                    gotHeaderLabel.text    = "Output: ✗ Did not match"
                    gotHeaderLabel.foreground = failColor
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(failBorder, 2, true),
                        JBUI.Borders.empty(2)
                    )
                }
                TestResult.Status.ERROR -> {
                    statusBadge.text       = "! Error"
                    statusBadge.foreground = errorColor
                    gotHeaderLabel.text    = "Error output:"
                    gotHeaderLabel.foreground = errorColor
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(errorBorder, 2, true),
                        JBUI.Borders.empty(2)
                    )
                }
                TestResult.Status.TIMEOUT -> {
                    statusBadge.text       = "⌛ Timeout"
                    statusBadge.foreground = timeoutColor
                    gotHeaderLabel.text    = "Output before timeout:"
                    gotHeaderLabel.foreground = timeoutColor
                    gotScroll.border       = BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(errorBorder, 2, true),
                        JBUI.Borders.empty(2)
                    )
                }
                TestResult.Status.STOPPED -> {
                    statusBadge.text       = "■ Stopped"
                    statusBadge.foreground = JBColor.GRAY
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

            this@CPTestToolWindowPanel.revalidate()
            this@CPTestToolWindowPanel.repaint()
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
        margin        = Insets(4, 6, 4, 6)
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
        val lineCount = maxOf(minLines, minOf(maxLines, area.text.lines().size))
        val lineH     = maxOf(16, area.getFontMetrics(area.font).height)
        val h         = lineH * lineCount + 14
        scroll.preferredSize = Dimension(100, h)
        scroll.maximumSize   = Dimension(Int.MAX_VALUE, h)
        scroll.minimumSize   = Dimension(50, lineH * minLines + 14)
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
