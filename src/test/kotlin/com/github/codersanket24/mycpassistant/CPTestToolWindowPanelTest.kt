package com.github.codersanket24.mycpassistant

import com.github.codersanket24.mycpassistant.settings.AppSettingsState
import com.github.codersanket24.mycpassistant.toolWindow.CPTestToolWindowPanel
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.Component
import java.awt.Container
import java.io.File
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

    private fun findButton(root: Component, partialText: String): JButton? {
        if (root is JButton && root.text.contains(partialText)) return root
        if (root is Container) {
            for (child in root.components) {
                findButton(child, partialText)?.let { return it }
            }
        }
        return null
    }
}
