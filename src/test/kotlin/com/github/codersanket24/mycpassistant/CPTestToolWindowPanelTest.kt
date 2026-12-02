package com.github.codersanket24.mycpassistant

import com.github.codersanket24.mycpassistant.model.ProblemMetadata
import com.github.codersanket24.mycpassistant.runner.CPTestRunner
import com.github.codersanket24.mycpassistant.runner.RunSummary
import com.github.codersanket24.mycpassistant.runner.TestCaseInput
import com.github.codersanket24.mycpassistant.runner.TestResult
import com.github.codersanket24.mycpassistant.settings.AppSettingsState
import com.github.codersanket24.mycpassistant.toolWindow.CPTestToolWindowPanel
import com.google.gson.Gson
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import java.awt.Component
import java.awt.Container
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JButton

class CPTestToolWindowPanelTest : BasePlatformTestCase() {

    private val createdTestDirs = mutableListOf<File>()

    override fun tearDown() {
        try {
            FileEditorManager.getInstance(project).openFiles.forEach {
                FileEditorManager.getInstance(project).closeFile(it)
            }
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
        FileEditorManager.getInstance(project).openFile(sourceFile, true)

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
        FileEditorManager.getInstance(project).openFile(file, true)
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
        FileEditorManager.getInstance(project).openFile(broken, true)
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

    private fun findTextAreas(root: Component): List<javax.swing.JTextArea> {
        val result = mutableListOf<javax.swing.JTextArea>()
        if (root is javax.swing.JTextArea) result.add(root)
        if (root is Container) {
            for (child in root.components) {
                result.addAll(findTextAreas(child))
            }
        }
        return result
    }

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
