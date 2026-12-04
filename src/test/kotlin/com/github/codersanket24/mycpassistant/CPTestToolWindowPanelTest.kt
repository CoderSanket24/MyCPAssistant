package com.github.codersanket24.mycpassistant

import com.github.codersanket24.mycpassistant.generator.ProblemFileGenerator
import com.github.codersanket24.mycpassistant.model.ProblemData
import com.github.codersanket24.mycpassistant.model.ProblemMetadata
import com.github.codersanket24.mycpassistant.model.TestCase
import com.github.codersanket24.mycpassistant.runner.CPTestRunner
import com.github.codersanket24.mycpassistant.runner.RunSummary
import com.github.codersanket24.mycpassistant.runner.TestCaseInput
import com.github.codersanket24.mycpassistant.runner.TestResult
import com.github.codersanket24.mycpassistant.server.CompanionServerService
import com.github.codersanket24.mycpassistant.settings.AppSettingsConfigurable
import com.github.codersanket24.mycpassistant.settings.AppSettingsState
import com.github.codersanket24.mycpassistant.toolWindow.CPTestToolWindowPanel
import com.google.gson.Gson
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.Component
import java.awt.Container
import java.awt.Point
import java.awt.Rectangle
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JButton
import javax.swing.JSpinner
import javax.swing.SwingUtilities
import kotlin.math.abs

class CPTestToolWindowPanelTest : BasePlatformTestCase() {

    private val createdTestDirs = mutableListOf<File>()

    override fun tearDown() {
        try {
            FileEditorManager.getInstance(project).openFiles.forEach {
                FileEditorManager.getInstance(project).closeFile(it)
            }
            AppSettingsState.getInstance().loadState(AppSettingsState())
            project.service<CompanionServerService>().dispose()
            createdTestDirs.forEach { it.deleteRecursively() }
            createdTestDirs.clear()
        } finally {
            super.tearDown()
        }
    }

    fun testResolveOrCreateTestCasesDirDoesNotRequireCallerWriteAction() {
        val basePath = project.basePath ?: error("Expected project.basePath in platform test")
        val baseDir = File(basePath).apply { mkdirs() }
        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(baseDir)

        val testDirName = AppSettingsState.getInstance().testCasesDirectory.ifBlank { ".cptests" }
        val testDirIo = File(baseDir, testDirName)
        testDirIo.deleteRecursively()
        createdTestDirs.add(testDirIo)

        val sourceFile = myFixture.addFileToProject("InsertionSort.java", "public class InsertionSort {}").virtualFile

        // Simulate EDT without an active write action (like Swing button clicks)
        assertFalse(
            "Precondition: EDT button listener runs without write access",
            ApplicationManager.getApplication().isWriteAccessAllowed
        )

        val resolved = CPTestToolWindowPanel.resolveOrCreateTestCasesDir(project, sourceFile)
        assertNotNull("Expected test cases dir to be created cleanly", resolved)
        assertTrue(resolved!!.isDirectory)
        assertTrue(testDirIo.exists())
    }

    fun testManualJavaFileAddTestCaseAndRunAllWithoutPriorTestDir() {
        val basePath = project.basePath ?: error("Expected project.basePath in platform test")
        val baseDir = File(basePath).apply { mkdirs() }
        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(baseDir)

        val testDirName = AppSettingsState.getInstance().testCasesDirectory.ifBlank { ".cptests" }
        val testDirIo = File(baseDir, testDirName)
        testDirIo.deleteRecursively()
        createdTestDirs.add(testDirIo)

        val psiFile = myFixture.addFileToProject(
            "InsertionSort.java",
            """
            public class InsertionSort {
                public static void main(String[] args) {
                    System.out.println("sorted");
                }
            }
            """.trimIndent()
        )
        val sourceFile = psiFile.virtualFile
        OpenFileDescriptor(project, sourceFile).navigate(true)

        assertTrue(CPTestToolWindowPanel.isSolutionFile(project, sourceFile))

        val panel = CPTestToolWindowPanel(project)
        Disposer.register(testRootDisposable, panel)
        panel.refreshFromActiveEditor()

        assertFalse(
            "Precondition: UI click happens outside write action",
            ApplicationManager.getApplication().isWriteAccessAllowed
        )

        val addButton = findButton(panel, "Add Test Case")
            ?: error("Could not find Add Test Case button")
        addButton.doClick()

        val testVDir = VfsUtil.findFileByIoFile(testDirIo, true)
        assertNotNull("Expected .cptests directory to exist after Add Test Case", testVDir)
        assertNotNull(testVDir!!.findChild("InsertionSort_input1.txt"))
        assertNotNull(testVDir.findChild("InsertionSort_output1.txt"))
        assertNotNull(testVDir.findChild("InsertionSort_input2.txt"))
        assertNotNull(testVDir.findChild("InsertionSort_output2.txt"))

        val runAllButton = findButton(panel, "Run All")
            ?: error("Could not find Run All button")
        runAllButton.doClick()

        assertTrue(CPTestToolWindowPanel.hasTestCases(project, sourceFile))
    }

    fun testIsSolutionFileFiltersNonSolutionFiles() {
        val javaFile = myFixture.addFileToProject("QuickSort.java", "class QuickSort {}").virtualFile
        val readmeFile = myFixture.addFileToProject("README.md", "# Notes").virtualFile

        assertTrue(CPTestToolWindowPanel.isSolutionFile(project, javaFile))
        assertFalse(CPTestToolWindowPanel.isSolutionFile(project, readmeFile))
    }

    fun testRunnerCapturesStderrAndSingleCompileErrorAndTimeoutAndStop() {
        // 1. Passing solution with System.err debug logging
        val okFile = myFixture.addFileToProject(
            "DebugEcho.java",
            """
            import java.util.Scanner;
            public class DebugEcho {
                public static void main(String[] args) {
                    Scanner sc = new Scanner(System.in);
                    int x = sc.nextInt();
                    System.err.println("debug x=" + x);
                    System.out.println(x * 2);
                }
            }
            """.trimIndent()
        ).virtualFile

        val okSummaryRef = AtomicReference<RunSummary?>()
        CPTestRunner.runTests(
            project = project,
            sourceFile = okFile,
            testCases = listOf(TestCaseInput(1, "21\n", "42\n")),
            onComplete = { okSummaryRef.set(it) },
        )
        waitUntil { okSummaryRef.get() != null }

        val okSummary = okSummaryRef.get()!!
        assertNull(okSummary.compileError)
        assertEquals(1, okSummary.results.size)
        assertEquals(TestResult.Status.PASS, okSummary.results[0].status)
        assertTrue(okSummary.results[0].stderr.contains("debug x=21"))

        // 2. Panel displays Debug (stderr) section when showing PASS result with stderr
        val panel = CPTestToolWindowPanel(project)
        Disposer.register(testRootDisposable, panel)
        panel.loadFromFile(okFile, "DebugEcho")
        panel.showResults(okSummary.results)
        val stderrLabel = findLabel(panel, "Debug (stderr)")
        assertNotNull("Expected Debug (stderr) label in panel", stderrLabel)
        assertTrue("Expected Debug (stderr) panel to be visible", stderrLabel!!.parent.isVisible)

        // 3. Compile error is reported ONCE (not duplicated per card) and shown in compile error banner
        val badFile = myFixture.addFileToProject(
            "BrokenSolution.java",
            "public class BrokenSolution { invalid syntax here }"
        ).virtualFile
        val compileErrRef = AtomicReference<String?>()
        val badSummaryRef = AtomicReference<RunSummary?>()
        CPTestRunner.runTests(
            project = project,
            sourceFile = badFile,
            testCases = listOf(TestCaseInput(1, "1", "1"), TestCaseInput(2, "2", "2")),
            onCompileError = { compileErrRef.set(it) },
            onComplete = { badSummaryRef.set(it) },
        )
        waitUntil { badSummaryRef.get() != null }

        val badSummary = badSummaryRef.get()!!
        assertNotNull("Expected compileError text", badSummary.compileError)
        assertNotNull("Expected onCompileError callback", compileErrRef.get())
        assertTrue("Expected no duplicated per-card results on compile failure", badSummary.results.isEmpty())

        // 4. Custom short timeout marks long sleep as TIMEOUT
        val slowFile = myFixture.addFileToProject(
            "SlowSolution.java",
            """
            public class SlowSolution {
                public static void main(String[] args) throws Exception {
                    Thread.sleep(2500);
                    System.out.println("done");
                }
            }
            """.trimIndent()
        ).virtualFile
        val slowSummaryRef = AtomicReference<RunSummary?>()
        CPTestRunner.runTests(
            project = project,
            sourceFile = slowFile,
            testCases = listOf(TestCaseInput(1, "", "done")),
            timeoutMs = 350L,
            onComplete = { slowSummaryRef.set(it) },
        )
        waitUntil { slowSummaryRef.get() != null }
        assertEquals(TestResult.Status.TIMEOUT, slowSummaryRef.get()!!.results[0].status)

        // 5. RunHandle cancellation stops an active run cleanly
        val hangFile = myFixture.addFileToProject(
            "HangSolution.java",
            """
            public class HangSolution {
                public static void main(String[] args) throws Exception {
                    Thread.sleep(10000);
                    System.out.println("never");
                }
            }
            """.trimIndent()
        ).virtualFile
        val cancelSummaryRef = AtomicReference<RunSummary?>()
        lateinit var handle: CPTestRunner.RunHandle
        handle = CPTestRunner.runTests(
            project = project,
            sourceFile = hangFile,
            testCases = listOf(TestCaseInput(1, "", "never")),
            timeoutMs = 10_000L,
            onPhaseChange = { phase ->
                if (phase.startsWith("Running")) {
                    handle.cancel()
                }
            },
            onComplete = { cancelSummaryRef.set(it) },
        )
        waitUntil { cancelSummaryRef.get() != null }
        val cancelledSummary = cancelSummaryRef.get()!!
        assertTrue(cancelledSummary.cancelled)
        assertEquals(TestResult.Status.STOPPED, cancelledSummary.results[0].status)
    }

    fun testPanelLoadsMetadataSubtitleAndUrlLink() {
        val basePath = project.basePath ?: error("Expected project.basePath")
        val baseDir = File(basePath).apply { mkdirs() }
        val testDirName = AppSettingsState.getInstance().testCasesDirectory.ifBlank { ".cptests" }
        val testDirIo = File(baseDir, testDirName).apply { mkdirs() }
        createdTestDirs.add(testDirIo)

        val meta = ProblemMetadata(
            name = "A. Watermelon",
            group = "Codeforces Round 4",
            url = "https://codeforces.com/problemset/problem/4/A",
            timeLimit = 1000L,
            memoryLimit = 64,
        )
        File(testDirIo, "Watermelon.meta.json").writeText(Gson().toJson(meta))
        File(testDirIo, "Watermelon_input1.txt").writeText("4\n")
        File(testDirIo, "Watermelon_output1.txt").writeText("YES\n")
        VfsUtil.markDirtyAndRefresh(false, true, true, testDirIo)

        val wfFile = myFixture.addFileToProject("Watermelon.java", "public class Watermelon {}").virtualFile
        val panel = CPTestToolWindowPanel(project)
        Disposer.register(testRootDisposable, panel)
        panel.loadFromFile(wfFile, "Watermelon")

        val metaLabel = findLabel(panel, "Codeforces Round 4")
        assertNotNull("Expected metadata label in panel", metaLabel)
        assertTrue(metaLabel!!.isVisible)
        assertTrue(metaLabel.text.contains("1000 ms"))
        assertTrue(metaLabel.text.contains("64 MB"))

        val link = findActionLink(panel, "Open Problem")
        assertNotNull("Expected Open Problem link", link)
        assertTrue(link!!.isVisible)
    }

    fun testEmptyStateCollapseToggleDiffAcceptAndCompileErrorBanner() {
        // 1. Fresh panel with no open files starts on onboarding empty state
        val panel = CPTestToolWindowPanel(project)
        Disposer.register(testRootDisposable, panel)
        assertTrue("Expected empty state initially", panel.isShowingEmptyState())
        assertNotNull("Expected Create CP File button in empty state", findButton(panel, "Create CP File"))
        assertNotNull("Expected Settings button in empty state", findButton(panel, "Settings"))

        // 2. Loading a manual Java file switches out of empty state
        val file = myFixture.addFileToProject(
            "SampleDiff.java",
            """
            public class SampleDiff {
                public static void main(String[] args) {
                    System.out.println("actual");
                }
            }
            """.trimIndent()
        ).virtualFile
        OpenFileDescriptor(project, file).navigate(true)
        panel.loadFromFile(file, "SampleDiff")
        assertFalse("Expected test cards view after loading solution file", panel.isShowingEmptyState())

        // 3. Showing a FAIL result reveals Diff, Accept, and Re-run Failed buttons
        val failResult = TestResult(
            index = 1,
            input = "",
            expected = "expected",
            got = "actual",
            status = TestResult.Status.FAIL,
            timeMs = 15L,
        )
        panel.showResults(listOf(failResult))
        val diffBtn = findButton(panel, "Diff")
        val acceptBtn = findButton(panel, "Accept")
        val rerunFailedBtn = findButton(panel, "Failed")
        assertNotNull("Expected Diff button", diffBtn)
        assertTrue(diffBtn!!.isVisible)
        assertNotNull("Expected Accept button", acceptBtn)
        assertTrue(acceptBtn!!.isVisible)
        assertNotNull("Expected Failed rerun button", rerunFailedBtn)
        assertTrue(rerunFailedBtn!!.isVisible)

        acceptBtn.doClick()
        assertEquals("actual", findTextAreas(panel).filter { it.isEditable }[1].text)

        // 4. Collapse/Expand All button collapses cards and FAIL auto-expands
        val collapseAllBtn = findButtonByTooltip(panel, "Collapse all test cases")
        assertNotNull("Expected Collapse All icon button", collapseAllBtn)
        assertFalse(panel.areAllCardsCollapsed())
        collapseAllBtn!!.doClick()
        assertTrue(panel.areAllCardsCollapsed())

        // Auto-expand when FAIL is reported again
        panel.showResults(listOf(failResult))
        assertFalse("FAIL card should auto-expand", panel.areAllCardsCollapsed())

        // 5. Clicking Run All on broken Java displays single Compilation Error banner
        val broken = myFixture.addFileToProject("BadSyntax.java", "public class BadSyntax { oops }").virtualFile
        OpenFileDescriptor(project, broken).navigate(true)
        panel.loadFromFile(broken, "BadSyntax")
        findButton(panel, "Run All")!!.doClick()

        waitUntil {
            val stats = findLabel(panel, "Compile Error")
            stats != null && stats.isVisible
        }
        val compileTitle = findLabel(panel, "Compilation Error")
        assertNotNull(compileTitle)
        assertTrue(compileTitle!!.parent.parent.isVisible)
    }

    fun testCopyCodeAsMainServerStatusAndAutoCollapsePassed() {
        val port = ServerSocket(0).use { it.localPort }
        val settings = AppSettingsState.getInstance()
        settings.listenerPort = port
        settings.copyAsMain = true
        settings.autoCollapsePassed = true

        val serverService = project.service<CompanionServerService>()
        serverService.restart()

        val statusRef = AtomicReference<CompanionServerService.ServerStatus?>(serverService.getStatus())
        project.messageBus.connect(testRootDisposable).subscribe(
            CompanionServerService.SERVER_STATUS_TOPIC,
            CompanionServerService.ServerStatusListener { statusRef.set(it) }
        )

        val panel = CPTestToolWindowPanel(project)
        Disposer.register(testRootDisposable, panel)
        val badge = findLabel(panel, ":$port Listening")
        assertNotNull("Expected live listener status pill in footer", badge)

        // Open a solution with package + 2 test cases
        val solFile = myFixture.addFileToProject(
            "SubmitTest.java",
            """
            package practice.round1;
            import java.util.*;
            public class SubmitTest {
                public static void main(String[] args) {}
            }
            """.trimIndent()
        ).virtualFile
        OpenFileDescriptor(project, solFile).navigate(true)
        panel.loadFromFile(solFile, "SubmitTest")
        findButton(panel, "Add Test Case")!!.doClick()

        // Click Copy code button -> copies with package stripped & public class Main
        val copyBtn = findButtonByTooltip(panel, "Copy solution code to clipboard")
        assertNotNull("Expected Copy code button", copyBtn)
        assertTrue(copyBtn!!.isVisible)
        copyBtn.doClick()

        val copiedText = CopyPasteManager.getInstance().contents?.getTransferData(DataFlavor.stringFlavor) as? String
        assertNotNull(copiedText)
        assertFalse("Package should be stripped when copyAsMain=true", copiedText!!.contains("package practice"))
        assertTrue("Class should be renamed to Main", copiedText.contains("public class Main {"))

        // Auto-collapse passing card when multiple cards finish and Test #2 fails
        panel.showResults(
            listOf(
                TestResult(1, "1", "1", "1", TestResult.Status.PASS, 10L),
                TestResult(2, "2", "2", "3", TestResult.Status.FAIL, 12L),
            )
        )
        assertFalse("Should not collapse all because card 2 failed", panel.areAllCardsCollapsed())

        // Server dispose stops listener and updates status
        serverService.dispose()
        waitUntil { statusRef.get()?.running == false }
        assertNotNull(findLabel(panel, ":$port Stopped"))
    }

    fun testSettingsConfigurableResetApplyAndValidation() {
        val configurable = AppSettingsConfigurable()
        try {
            val component = configurable.createComponent()
            assertFalse(configurable.isModified)

            val checkboxes = findComponents<JBCheckBox>(component)
            assertEquals(3, checkboxes.size)
            checkboxes.forEach { it.isSelected = true }
            assertTrue(configurable.isModified)

            // Reject invalid float tolerance
            val tolField = findComponents<JBTextField>(component).first { it.emptyText.text.contains("1e-6") }
            tolField.text = "not-a-number"
            var threw = false
            try {
                configurable.apply()
            } catch (_: ConfigurationException) {
                threw = true
            }
            assertTrue("Expected ConfigurationException on invalid float tolerance", threw)

            // Valid values save cleanly
            tolField.text = "1e-6"
            val spinners = findComponents<JSpinner>(component)
            spinners[1].value = 2500
            configurable.apply()

            val state = AppSettingsState.getInstance()
            assertEquals(2500, state.defaultTimeoutMs)
            assertEquals(1e-6, state.parsedFloatTolerance()!!, 1e-12)
            assertTrue(state.strictWhitespace)
            assertTrue(state.autoCollapsePassed)
            assertTrue(state.copyAsMain)

            // Reset to Default template button restores DEFAULT_TEMPLATE
            val templateArea = findTextAreas(component).first()
            templateArea.text = "// custom"
            findButton(component, "Reset to Default")!!.doClick()
            assertEquals(AppSettingsState.DEFAULT_TEMPLATE, templateArea.text)
        } finally {
            configurable.disposeUIResources()
        }
    }

    fun testResponsiveLayoutAndCompactIconButtons() {
        val port = ServerSocket(0).use { it.localPort }
        AppSettingsState.getInstance().listenerPort = port
        project.service<CompanionServerService>().restart()

        val file = myFixture.addFileToProject(
            "TwoSets.java",
            """
            public class TwoSets {
                public static void main(String[] args) {
                    System.out.println("NO");
                }
            }
            """.trimIndent()
        ).virtualFile
        val testDirIo = File(project.basePath!!, AppSettingsState.getInstance().testCasesDirectory.ifBlank { ".cptests" })
            .apply { mkdirs() }
        createdTestDirs.add(testDirIo)
        File(testDirIo, "TwoSets.meta.json").writeText(
            Gson().toJson(ProblemMetadata("Two Sets", "CSES", "https://cses.fi/problemset/task/1092", 1000L, 512))
        )
        File(testDirIo, "TwoSets_input1.txt").writeText("7\n")
        File(testDirIo, "TwoSets_output1.txt").writeText("YES\n4\n1 2 4 7\n3\n3 5 6\n")
        VfsUtil.markDirtyAndRefresh(false, true, true, testDirIo)

        val panel = CPTestToolWindowPanel(project)
        Disposer.register(testRootDisposable, panel)
        panel.loadFromFile(file, "TwoSets")
        panel.showResults(listOf(TestResult(1, "7\n", "YES\n4\n1 2 4 7\n3\n3 5 6\n", "NO\n", TestResult.Status.FAIL, 14L)))

        // 1. Icon-only buttons are compact squares with balanced border spacing (not Darcula 72px wide)
        val collapseAllBtn = findButtonByTooltip(panel, "Collapse all test cases")!!
        val copyCodeBtn = findButtonByTooltip(panel, "Copy solution code to clipboard")!!
        val settingsBtn = findComponents<JButton>(panel)
            .first { it.text.isEmpty() && it.toolTipText?.contains("Open Custom CP Companion Settings") == true }
        val runOneBtn = findButtonByTooltip(panel, "Run only this test case")!!
        val deleteBtn = findButtonByTooltip(panel, "Delete this test case")!!

        listOf(collapseAllBtn, copyCodeBtn, settingsBtn, runOneBtn, deleteBtn).forEach { btn ->
            val pref = btn.preferredSize
            assertTrue("Expected compact square icon button (${btn.toolTipText}), got $pref", pref.width in JBUI.scale(24)..JBUI.scale(32))
            assertEquals("Expected square icon button (${btn.toolTipText})", pref.width, pref.height)
        }

        val addBtn = findButton(panel, "Add Test Case")!!
        val runAllBtn = findButton(panel, "Run All")!!
        val rerunFailedBtn = findButton(panel, "Failed")!!
        val statusBadge = findLabel(panel, ":$port Listening")!!
        val cardTitleLabel = findLabel(panel, "Test #1")!!
        val cardStatusBadge = findLabel(panel, "Failed")!!

        // 2. Wide sidebar (~480px): footer controls sit centered on a single row without stretching pill height
        resizeAndLayout(panel, 480, 700)
        assertEquals("Test #1 title must not truncate at 480px", cardTitleLabel.preferredSize.width, cardTitleLabel.width)
        assertEquals("Test #1 status badge must not truncate at 480px", cardStatusBadge.preferredSize.width, cardStatusBadge.width)
        assertEquals(addBtn.preferredSize.width, addBtn.width)
        assertEquals(settingsBtn.preferredSize.width, settingsBtn.width)
        assertTrue("Expected compact status pill, got height=${statusBadge.height}", statusBadge.height <= statusBadge.preferredSize.height + 2)
        val wideBadgeCenterY = boundsIn(panel, statusBadge).let { it.y + it.height / 2 }
        val wideAddCenterY = boundsIn(panel, addBtn).let { it.y + it.height / 2 }
        assertTrue("Expected single-row vertically centered footer at 480px", abs(wideBadgeCenterY - wideAddCenterY) <= 4)
        assertEquals(
            "Expected Run All and Collapse All on the same header row without wrapping/clipping at 480px",
            boundsIn(panel, collapseAllBtn).let { it.y + it.height / 2 },
            boundsIn(panel, runAllBtn).let { it.y + it.height / 2 },
        )
        assertEquals("Run All button must keep full unclipped height", runAllBtn.preferredSize.height, runAllBtn.height)
        assertEquals("Run All parent must have enough height with zero vertical clipping", runAllBtn.parent.preferredSize.height, runAllBtn.parent.height)

        // Short 1-line Input and 5-line Expected (< maxLines=8) should not display spurious vertical scrollbars
        val inputScroll = findComponents<JBScrollPane>(panel)
            .firstOrNull { (it.viewport.view as? javax.swing.JTextArea)?.text == "7\n" }
        val expectedScroll = findComponents<JBScrollPane>(panel)
            .firstOrNull { (it.viewport.view as? javax.swing.JTextArea)?.text?.startsWith("YES\n4\n") == true }
        assertNotNull("Expected 1-line Input scroll pane", inputScroll)
        assertNotNull("Expected 5-line Expected scroll pane", expectedScroll)
        assertFalse("1-line Input area should not show unnecessary vertical scrollbar", inputScroll!!.verticalScrollBar.isVisible)
        assertFalse("5-line Expected area should not show unnecessary vertical scrollbar", expectedScroll!!.verticalScrollBar.isVisible)

        val acceptBtn = findButton(panel, "Accept")!!
        val diffBtn = findButton(panel, "Diff")!!

        // 3. Narrow sidebar (~240px & ~210px): wraps cleanly with zero clipping or off-screen overflow
        for (narrowW in listOf(240, 210)) {
            resizeAndLayout(panel, narrowW, 720)
            assertEquals("Test #1 title must stay readable at width=$narrowW", cardTitleLabel.preferredSize.width, cardTitleLabel.width)
            assertEquals("Test #1 status badge must stay readable at width=$narrowW", cardStatusBadge.preferredSize.width, cardStatusBadge.width)
            listOf(collapseAllBtn, copyCodeBtn, rerunFailedBtn, runAllBtn, runOneBtn, deleteBtn, acceptBtn, diffBtn, addBtn, settingsBtn).forEach { btn ->
                assertTrue("Expected visible button ${btn.text.ifEmpty { btn.toolTipText }}", btn.isVisible)
                val b = boundsIn(panel, btn)
                assertTrue("Button left edge clipped at width=$narrowW: $b", b.x >= 0)
                assertTrue("Button right edge clipped at width=$narrowW: $b", b.x + b.width <= narrowW)
                assertTrue("Button height clipped vertically at width=$narrowW: $b vs ${btn.preferredSize}", btn.height >= btn.preferredSize.height && btn.y + btn.height <= btn.parent.height)
                assertTrue("Button width crushed at width=$narrowW: $b vs ${btn.preferredSize}", b.width >= minOf(btn.preferredSize.width, narrowW - 20))
            }
            val addBounds = boundsIn(panel, addBtn)
            val badgeBounds = boundsIn(panel, statusBadge)
            assertTrue("Footer status badge should wrap below Add Test Case at width=$narrowW ($badgeBounds vs $addBounds)", badgeBounds.y >= addBounds.y + addBounds.height)
            assertTrue("Status badge clipped horizontally at width=$narrowW: $badgeBounds", badgeBounds.x >= 0 && badgeBounds.x + badgeBounds.width <= narrowW)
        }

        // 4. Slow incremental collapse down to 160px followed by slow incremental expand back to 380px
        for (w in 360 downTo 160 step 20) {
            resizeAndLayout(panel, w, 720)
        }
        for (w in 175..380 step 15) {
            resizeAndLayout(panel, w, 720)
        }
        assertEquals(
            "Header action buttons must unwrap cleanly onto a single row after slow expand to 380px",
            boundsIn(panel, collapseAllBtn).let { it.y + it.height / 2 },
            boundsIn(panel, runAllBtn).let { it.y + it.height / 2 },
        )
        assertEquals("Test #1 title must stay full-width after slow expand", cardTitleLabel.preferredSize.width, cardTitleLabel.width)
        assertEquals("Test #1 status badge must stay full-width after slow expand", cardStatusBadge.preferredSize.width, cardStatusBadge.width)
    }

    fun testDeleteFirstAndLastTestCaseAndDefaultRootOutputDirectory() {
        val basePath = project.basePath ?: error("Expected project.basePath")
        val testDirName = AppSettingsState.getInstance().testCasesDirectory.ifBlank { ".cptests" }
        val testDirIo = File(basePath, testDirName).apply { deleteRecursively() }
        createdTestDirs.add(testDirIo)

        // 1. Default outputDirectory = "." generates solution at project root (not inside src/)
        assertEquals(".", AppSettingsState.getInstance().outputDirectory)
        val problem = ProblemData(
            name = "A. Alpha",
            group = "Manual",
            url = "",
            timeLimit = 1000L,
            memoryLimit = 256,
            tests = listOf(
                TestCase("11\n", "22\n"),
                TestCase("33\n", "44\n"),
            ),
        )
        try {
            ProblemFileGenerator.generate(project, problem)
            waitUntil { File(basePath, "Alpha.java").exists() && File(testDirIo, "Alpha_input2.txt").exists() }
            assertFalse("Should not create src/ directory when default outputDirectory is '.'", File(basePath, "src/Alpha.java").exists())

            val sourceFile = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(File(basePath, "Alpha.java"))!!
            val panel = CPTestToolWindowPanel(project)
            Disposer.register(testRootDisposable, panel)
            panel.loadFromFile(sourceFile, "Alpha")

            // 2. Delete Test #1 when 2 cards exist -> old Test #2 becomes Test #1 cleanly
            val deleteFirstBtn = findComponents<JButton>(panel)
                .first { it.toolTipText?.contains("Delete this test case") == true }
            deleteFirstBtn.doClick()
            assertNotNull(findLabel(panel, "Test #1"))
            assertNull("Expected only Test #1 after deleting first card out of 2", findLabel(panel, "Test #2"))
            assertEquals("33\n", findTextAreas(panel).filter { it.isEditable }[0].text)
            assertNull("Expected Alpha_input2.txt to be deleted from .cptests", File(testDirIo, "Alpha_input2.txt").takeIf { it.exists() })

            // 3. Delete the remaining Test #1 -> card is actually removed and _input1/_output1 deleted
            val deleteRemainingBtn = findComponents<JButton>(panel)
                .first { it.toolTipText?.contains("Delete this test case") == true }
            deleteRemainingBtn.doClick()
            assertNull("Expected Test #1 to be removed after deleting last card", findLabel(panel, "Test #1"))
            assertNotNull("Expected No test cases placeholder", findLabel(panel, "No test cases"))
            assertFalse("File context should remain active (not onboarding empty state)", panel.isShowingEmptyState())
            assertFalse("Expected Alpha_input1.txt to be deleted", File(testDirIo, "Alpha_input1.txt").exists())
            assertFalse("Expected Alpha_output1.txt to be deleted", File(testDirIo, "Alpha_output1.txt").exists())

            // 4. Adding a test case afterward recreates Test #1 cleanly
            findButton(panel, "Add Test Case")!!.doClick()
            assertNotNull("Expected Test #1 after Add Test Case", findLabel(panel, "Test #1"))
            assertTrue("Expected Alpha_input1.txt recreated on disk", File(testDirIo, "Alpha_input1.txt").exists())
        } finally {
            ApplicationManager.getApplication().runWriteAction {
                LocalFileSystem.getInstance().findFileByIoFile(File(basePath, "Alpha.java"))?.delete(this)
            }
            File(basePath, "Alpha.java").delete()
        }
    }

    private fun resizeAndLayout(panel: CPTestToolWindowPanel, width: Int, height: Int) {
        panel.setSize(width, height)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        repeat(3) {
            layoutTree(panel)
        }
    }

    private fun layoutTree(component: Component) {
        if (component is Container) {
            component.doLayout()
            for (child in component.components) {
                layoutTree(child)
            }
        }
    }

    private fun boundsIn(root: Container, target: Component): Rectangle {
        val topLeft = SwingUtilities.convertPoint(target.parent, Point(target.x, target.y), root)
        return Rectangle(topLeft.x, topLeft.y, target.width, target.height)
    }

    private fun waitUntil(timeoutMs: Long = 20_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(25)
        }
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertTrue("Timed out after ${timeoutMs}ms waiting for condition", predicate())
    }

    private fun findButton(root: Component, partialText: String): JButton? {
        if (root is JButton && root.text.contains(partialText)) return root
        if (root is Container) {
            for (child in root.components) {
                findButton(child, partialText)?.let { return it }
            }
        }
        return null
    }

    private fun findButtonByTooltip(root: Component, partialTooltip: String): JButton? {
        if (root is JButton && root.toolTipText?.contains(partialTooltip) == true) return root
        if (root is Container) {
            for (child in root.components) {
                findButtonByTooltip(child, partialTooltip)?.let { return it }
            }
        }
        return null
    }

    private fun findLabel(root: Component, partialText: String): JBLabel? {
        if (root is JBLabel && root.text.contains(partialText)) return root
        if (root is Container) {
            for (child in root.components) {
                findLabel(child, partialText)?.let { return it }
            }
        }
        return null
    }

    private inline fun <reified T : Component> findComponents(root: Component): List<T> {
        val result = mutableListOf<T>()
        val queue = ArrayDeque<Component>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current is T) result.add(current)
            if (current is Container) {
                current.components.forEach { queue.add(it) }
            }
        }
        return result
    }

    private fun findTextAreas(root: Component): List<javax.swing.JTextArea> = findComponents(root)

    private fun findActionLink(root: Component, partialText: String): ActionLink? {
        if (root is ActionLink && root.text.contains(partialText)) return root
        if (root is Container) {
            for (child in root.components) {
                findActionLink(child, partialText)?.let { return it }
            }
        }
        return null
    }
}
