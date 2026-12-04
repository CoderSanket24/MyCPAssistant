package com.github.codersanket24.mycpassistant.generator

import com.github.codersanket24.mycpassistant.model.ProblemData
import com.github.codersanket24.mycpassistant.model.ProblemMetadata
import com.github.codersanket24.mycpassistant.runner.CPRunConfigurationManager
import com.github.codersanket24.mycpassistant.settings.AppSettingsState
import com.google.gson.GsonBuilder
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import java.io.File
import java.time.LocalDate

/**
 * Responsible for all file-system operations triggered by a parsed problem:
 *
 *  1. Sanitise the problem name → valid identifier.
 *  2. Resolve (and create) the output directory inside the project.
 *  3. Expand the user's code template with concrete values.
 *  4. Write the solution source file into `outputDirectory` and test cases
 *     into `testCasesDirectory` (.cptests/) so the code directory stays uncluttered.
 *  5. Open the solution file in the editor on the EDT.
 *  6. Show a success notification balloon.
 */
object ProblemFileGenerator {

    private val log = thisLogger()
    private val metaGson = GsonBuilder().setPrettyPrinting().create()
    private const val NOTIFICATION_GROUP = "MyCPAssistant"

    // ── Public API ─────────────────────────────────────────────────────────

    fun generate(project: Project, problem: ProblemData) {
        val settings   = AppSettingsState.getInstance()
        val safeName   = sanitizeName(problem.name)
        val projectDir = project.basePath
            ?: return log.warn("Project base path is null; cannot generate files.")

        val relOutDir = settings.outputDirectory.trim().ifBlank { "." }
        val outDir = File(projectDir, relOutDir).canonicalFile
        val testDirName = settings.testCasesDirectory.ifBlank { ".cptests" }
        val testDir = File(projectDir, testDirName).canonicalFile

        WriteCommandAction.runWriteCommandAction(project) {
            try {
                // 1. Ensure solution output directory exists
                val outVDir = VfsUtil.createDirectoryIfMissing(FileUtil.toSystemIndependentName(outDir.absolutePath))
                    ?: error("Could not create output directory: ${outDir.absolutePath}")

                // 1b. Register solution directory as source root so IntelliJ compiles it
                ensureSourceRoot(project, outVDir)

                // 1c. Ensure dedicated test cases directory exists (single folder for all problems)
                val testVDir = VfsUtil.createDirectoryIfMissing(FileUtil.toSystemIndependentName(testDir.absolutePath)) ?: outVDir

                // 2. Write solution source file
                val sourceContent = expandTemplate(settings.codeTemplate, safeName, problem)
                val sourceFile    = writeFile(outVDir, "$safeName${settings.fileExtension}", sourceContent)

                // 3. Write test-case files into the dedicated test directory
                problem.tests.forEachIndexed { idx, tc ->
                    val n = idx + 1
                    writeFile(testVDir, "${safeName}_input$n.txt",  tc.input)
                    writeFile(testVDir, "${safeName}_output$n.txt", tc.output)
                }

                // 3b. Persist problem metadata alongside tests for time limits & problem links
                if (problem.url.isNotBlank() || problem.tests.isNotEmpty() || problem.group != "Manual") {
                    val metaJson = metaGson.toJson(ProblemMetadata.from(problem))
                    writeFile(testVDir, "${safeName}.meta.json", metaJson)
                }

                // 4. Open in editor + run config + populate CP Tests panel + notify (EDT)
                ApplicationManager.getApplication().invokeLater {
                    OpenFileDescriptor(project, sourceFile).navigate(/* requestFocus = */ true)
                    CPRunConfigurationManager.createOrUpdate(project, safeName, sourceFile, outDir)

                    // Auto-populate the CP Tests tool window with the new test cases
                    com.github.codersanket24.mycpassistant.toolWindow.CPTestToolWindowFactory
                        .showAndGetPanel(project)
                        ?.loadFromFile(sourceFile, safeName)

                    showNotification(
                        project,
                        "✅ Problem parsed: ${problem.name}",
                        "Created $safeName${settings.fileExtension} with ${problem.tests.size} test case(s) in $testDirName/.",
                    )
                }
            } catch (ex: Exception) {
                log.error("ProblemFileGenerator failed for '${problem.name}'", ex)
                ApplicationManager.getApplication().invokeLater {
                    showNotification(
                        project,
                        "❌ MyCPAssistant error",
                        "Could not generate files: ${ex.message}",
                        NotificationType.ERROR,
                    )
                }
            }
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    /**
     * Converts an arbitrary problem name into a valid Java/Kotlin identifier.
     *
     * "A. Watermelon"        → "Watermelon"
     * "1234A - Lucky Number" → "LuckyNumber"
     * "Two Sum"              → "TwoSum"
     */
    fun sanitizeName(rawName: String): String {
        // Drop leading contest-label patterns like "A.", "1234A -", "Problem B:"
        val stripped = rawName
            .replace(Regex("""^(?:(?:Problem|Task)\s+)?[A-Za-z0-9]+(?:\s*[.\-:]|\s*–)\s*""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifEmpty { rawName.trim() }

        return stripped
            .split(Regex("""[\s\-_.,!?]+"""))
            .filter { it.isNotBlank() }
            .joinToString("") { word ->
                word.replaceFirstChar { it.uppercaseChar() }
            }
            .replace(Regex("""[^A-Za-z0-9_$]"""), "_")
            .let { if (it.isNotEmpty() && it.first().isDigit()) "_$it" else it }
            .ifEmpty { "Solution" }
    }

    /**
     * Expands all `${'$'}{PLACEHOLDER}` tokens in the template string.
     */
    private fun expandTemplate(template: String, safeName: String, problem: ProblemData): String =
        template
            .replace("\${PROBLEM_NAME}",  safeName)
            .replace("\${DATE}",          LocalDate.now().toString())
            .replace("\${TIME_LIMIT}",    problem.timeLimit.toString())
            .replace("\${MEMORY_LIMIT}",  problem.memoryLimit.toString())
            .replace("\${URL}",           problem.url)
            .replace("\${GROUP}",         problem.group)

    /**
     * Creates (or overwrites) a file inside [parentVDir] using the VFS.
     */
    private fun writeFile(parentVDir: VirtualFile, name: String, content: String): VirtualFile {
        val existing = parentVDir.findChild(name)
        val vFile    = existing ?: parentVDir.createChildData(this, name)
        VfsUtil.saveText(vFile, content)
        return vFile
    }

    private fun showNotification(
        project: Project,
        title: String,
        content: String,
        type: NotificationType = NotificationType.INFORMATION,
    ) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(title, content, type)
            .notify(project)
    }

    /**
     * Registers [dir] as a source root in the first available module unless it is
     * already inside or overlapping an existing source root (e.g. `.` with `src/`).
     */
    private fun ensureSourceRoot(project: Project, dir: VirtualFile) {
        val module = ModuleManager.getInstance(project).modules.firstOrNull() ?: return
        val dirUrl = dir.url.trimEnd('/')
        ModuleRootModificationUtil.updateModel(module) { model ->
            val entry = model.contentEntries.firstOrNull { e ->
                val eUrl = e.url.trimEnd('/')
                dirUrl == eUrl || dirUrl.startsWith("$eUrl/")
            } ?: model.addContentEntry(dir)

            val overlapsExistingSource = entry.sourceFolders.any { sf ->
                val sfUrl = sf.url.trimEnd('/')
                sfUrl == dirUrl ||
                    dirUrl.startsWith("$sfUrl/") ||
                    sfUrl.startsWith("$dirUrl/")
            }
            if (!overlapsExistingSource) {
                entry.addSourceFolder(dir.url, /* isTestSource = */ false)
                log.info("ProblemFileGenerator: registered '${dir.path}' as source root")
            }
        }
    }
}
