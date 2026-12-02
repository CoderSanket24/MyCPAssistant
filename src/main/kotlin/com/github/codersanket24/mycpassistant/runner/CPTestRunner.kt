package com.github.codersanket24.mycpassistant.runner

import com.github.codersanket24.mycpassistant.settings.AppSettingsState
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max

/**
 * Compiles and runs CP solution test cases.
 *
 * ## Key design decisions
 *
 * ### Live editor content
 * Reads live in-memory content from [FileDocumentManager] so unsaved changes
 * are compiled and executed without forcing the user to hit Ctrl+S.
 *
 * ### Single compilation error + incremental per-test updates
 * Compilation runs once per batch. Errors are surfaced once via `compileError`
 * rather than duplicated across every card, and individual test outcomes stream
 * back via `onSingleComplete` as each test finishes.
 *
 * ### Cooperative cancellation
 * Callers receive a [RunHandle] to abort in-flight compilation or running processes.
 */
object CPTestRunner {

    private val log = thisLogger()
    const val TEST_TIMEOUT_MS    = 5_000
    const val COMPILE_TIMEOUT_MS = 30_000
    private const val MAX_STDERR_CHARS = 16_000

    /**
     * Handle returned by [runTests] / [runAll] allowing the caller to cancel an active run.
     */
    class RunHandle {
        private val cancelledFlag = AtomicBoolean(false)

        @Volatile
        private var activeProcess: Process? = null

        val isCancelled: Boolean get() = cancelledFlag.get()

        internal fun attachProcess(process: Process?) {
            activeProcess = process
            if (cancelledFlag.get() && process != null) {
                process.destroyForcibly()
            }
        }

        fun cancel() {
            if (cancelledFlag.compareAndSet(false, true)) {
                activeProcess?.destroyForcibly()
            }
        }
    }

    /**
     * Backwards-compatible entry point — safe to call from the EDT.
     */
    fun runAll(
        project: Project,
        sourceFile: VirtualFile,
        testCases: List<Pair<String, String>>,
        onStart: () -> Unit = {},
        onComplete: (List<TestResult>) -> Unit,
    ): RunHandle {
        val indexed = testCases.mapIndexed { idx, (inp, exp) -> TestCaseInput(idx + 1, inp, exp) }
        if (indexed.isEmpty()) {
            onStart()
            onComplete(emptyList())
            return RunHandle()
        }
        onStart()
        return runTests(
            project = project,
            sourceFile = sourceFile,
            testCases = indexed,
            onComplete = { summary -> onComplete(summary.results) },
        )
    }

    /**
     * Compiles [sourceFile] once and executes [testCases] sequentially with streaming progress,
     * cancellation support, stderr capture, and configurable matching rules.
     */
    fun runTests(
        project: Project,
        sourceFile: VirtualFile,
        testCases: List<TestCaseInput>,
        timeoutMs: Long = resolveDefaultTimeoutMs(),
        strictWhitespace: Boolean = resolveStrictWhitespace(),
        floatTolerance: Double? = resolveFloatTolerance(),
        onPhaseChange: (String) -> Unit = {},
        onSingleComplete: (TestResult) -> Unit = {},
        onCompileError: (String) -> Unit = {},
        onComplete: (RunSummary) -> Unit,
    ): RunHandle {
        val handle = RunHandle()
        if (testCases.isEmpty()) {
            onComplete(RunSummary(emptyList()))
            return handle
        }

        val effectiveTimeout = timeoutMs.coerceAtLeast(100L)

        ApplicationManager.getApplication().executeOnPooledThread {
            val summary = try {
                executeBatch(
                    sourceFile = sourceFile,
                    testCases = testCases,
                    handle = handle,
                    timeoutMs = effectiveTimeout,
                    strictWhitespace = strictWhitespace,
                    floatTolerance = floatTolerance,
                    onPhaseChange = onPhaseChange,
                    onSingleComplete = onSingleComplete,
                    onCompileError = onCompileError,
                )
            } catch (ex: Exception) {
                log.warn("CPTestRunner: unexpected error", ex)
                val errorResults = testCases.map { tc ->
                    TestResult(tc.index, tc.input, tc.expected, "", TestResult.Status.ERROR, 0L, "Unexpected error: ${ex.message}")
                }
                RunSummary(errorResults)
            }
            invokeOnEdt { onComplete(summary) }
        }

        return handle
    }

    // ── Core pipeline ──────────────────────────────────────────────────────

    private fun executeBatch(
        sourceFile: VirtualFile,
        testCases: List<TestCaseInput>,
        handle: RunHandle,
        timeoutMs: Long,
        strictWhitespace: Boolean,
        floatTolerance: Double?,
        onPhaseChange: (String) -> Unit,
        onSingleComplete: (TestResult) -> Unit,
        onCompileError: (String) -> Unit,
    ): RunSummary {
        val className = sourceFile.nameWithoutExtension
        val workDir   = createTempWorkDir(className)

        return try {
            // 1. Read live in-memory content
            val sourceContent = readVfsContent(sourceFile)
            if (sourceContent == null) {
                val errorMsg = "Cannot read source file: ${sourceFile.name}"
                invokeOnEdt { onCompileError(errorMsg) }
                return RunSummary(emptyList(), compileError = errorMsg)
            }

            if (handle.isCancelled) {
                return cancelledSummary(testCases, emptyList(), onSingleComplete)
            }

            // 2. Write to temp file for javac
            val srcFile = File(workDir, "$className.java")
            srcFile.parentFile.mkdirs()
            srcFile.writeText(sourceContent, Charsets.UTF_8)

            // 3. Compile
            invokeOnEdt { onPhaseChange("Compiling ${sourceFile.name}...") }
            val classOutDir = File(workDir, "classes").also { it.mkdirs() }
            val compileOutcome = compileSingleFile(srcFile, classOutDir, handle)

            if (handle.isCancelled || compileOutcome.cancelled) {
                return cancelledSummary(testCases, emptyList(), onSingleComplete)
            }

            if (compileOutcome.error != null) {
                invokeOnEdt { onCompileError(compileOutcome.error) }
                return RunSummary(emptyList(), compileError = compileOutcome.error)
            }

            // 4. Detect FQCN & runtime
            val mainClass = detectMainClass(sourceContent, className)
            val javaExe   = resolveJavaExe()

            // 5. Run each test case sequentially, streaming updates as each finishes
            val results = mutableListOf<TestResult>()
            val total = testCases.size
            for ((pos, tc) in testCases.withIndex()) {
                if (handle.isCancelled) {
                    return cancelledSummary(testCases.drop(pos), results, onSingleComplete)
                }

                invokeOnEdt { onPhaseChange("Running test #${tc.index} (${pos + 1}/$total)...") }
                val res = runSingleTest(
                    javaExe = javaExe,
                    classPath = classOutDir.absolutePath,
                    mainClass = mainClass,
                    testCase = tc,
                    timeoutMs = timeoutMs,
                    strictWhitespace = strictWhitespace,
                    floatTolerance = floatTolerance,
                    handle = handle,
                )
                results.add(res)
                invokeOnEdt { onSingleComplete(res) }

                if (handle.isCancelled) {
                    val remaining = testCases.drop(pos + 1)
                    return cancelledSummary(remaining, results, onSingleComplete)
                }
            }

            RunSummary(results, compileError = null, cancelled = false)
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun cancelledSummary(
        remaining: List<TestCaseInput>,
        completed: List<TestResult>,
        onSingleComplete: (TestResult) -> Unit,
    ): RunSummary {
        val all = completed.toMutableList()
        for (tc in remaining) {
            val stopped = TestResult(tc.index, tc.input, tc.expected, "", TestResult.Status.STOPPED, 0L)
            all.add(stopped)
            invokeOnEdt { onSingleComplete(stopped) }
        }
        return RunSummary(all, cancelled = true)
    }

    // ── Compilation ────────────────────────────────────────────────────────

    private data class CompileOutcome(val error: String? = null, val cancelled: Boolean = false)

    private fun compileSingleFile(srcFile: File, classOutDir: File, handle: RunHandle): CompileOutcome {
        val javacExe = resolveJavacExe()
        return try {
            val process = ProcessBuilder(
                javacExe,
                "-encoding", "UTF-8",
                "-d", classOutDir.absolutePath,
                srcFile.absolutePath,
            ).start()
            handle.attachProcess(process)

            val stdoutFuture = CompletableFuture.supplyAsync {
                process.inputStream.readBytes().toString(StandardCharsets.UTF_8)
            }
            val stderrFuture = CompletableFuture.supplyAsync {
                process.errorStream.readBytes().toString(StandardCharsets.UTF_8)
            }

            val finished = process.waitFor(COMPILE_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            handle.attachProcess(null)

            if (handle.isCancelled) {
                process.destroyForcibly()
                return CompileOutcome(cancelled = true)
            }

            if (!finished) {
                process.destroyForcibly()
                return CompileOutcome(error = "Compilation timed out after ${COMPILE_TIMEOUT_MS / 1000}s.")
            }

            val stdout = try { stdoutFuture.get(2, TimeUnit.SECONDS) } catch (_: Exception) { "" }
            val stderr = try { stderrFuture.get(2, TimeUnit.SECONDS) } catch (_: Exception) { "" }
            val exitCode = process.exitValue()
            if (exitCode == 0) {
                CompileOutcome()
            } else {
                val msg = (stderr.ifBlank { stdout }).trim().ifBlank { "javac exited with code $exitCode" }
                CompileOutcome(error = msg)
            }
        } catch (ex: Exception) {
            handle.attachProcess(null)
            CompileOutcome(error = "javac error: ${ex.message}")
        }
    }

    // ── Execution ──────────────────────────────────────────────────────────

    private fun runSingleTest(
        javaExe: String,
        classPath: String,
        mainClass: String,
        testCase: TestCaseInput,
        timeoutMs: Long,
        strictWhitespace: Boolean,
        floatTolerance: Double?,
        handle: RunHandle,
    ): TestResult {
        val start = System.currentTimeMillis()
        val index = testCase.index
        val input = testCase.input
        val expected = testCase.expected

        return try {
            val process = ProcessBuilder(javaExe, "-cp", classPath, mainClass).start()
            handle.attachProcess(process)

            // Feed stdin in daemon thread to avoid pipe deadlock on large inputs
            Thread {
                try { process.outputStream.use { it.write(input.toByteArray(StandardCharsets.UTF_8)) } }
                catch (_: Exception) {}
            }.also { it.isDaemon = true; it.start() }

            val stdoutFuture = CompletableFuture.supplyAsync {
                process.inputStream.readBytes().toString(StandardCharsets.UTF_8)
            }
            val stderrFuture = CompletableFuture.supplyAsync {
                process.errorStream.readBytes().toString(StandardCharsets.UTF_8)
            }

            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            val elapsed  = System.currentTimeMillis() - start
            handle.attachProcess(null)

            if (handle.isCancelled) {
                process.destroyForcibly()
                val partial = try { stdoutFuture.get(500, TimeUnit.MILLISECONDS) } catch (_: Exception) { "" }
                val stderr = try { stderrFuture.get(500, TimeUnit.MILLISECONDS) } catch (_: Exception) { "" }
                    .trimEnd().take(MAX_STDERR_CHARS)
                return TestResult(index, input, expected, partial, TestResult.Status.STOPPED, elapsed, stderr = stderr)
            }

            if (!finished) {
                process.destroyForcibly()
                val partial = try { stdoutFuture.get(1, TimeUnit.SECONDS) } catch (_: Exception) { "" }
                val stderr = try { stderrFuture.get(1, TimeUnit.SECONDS) } catch (_: Exception) { "" }
                    .trimEnd().take(MAX_STDERR_CHARS)
                return TestResult(index, input, expected, partial, TestResult.Status.TIMEOUT, elapsed, stderr = stderr)
            }

            val stdout   = stdoutFuture.get(2, TimeUnit.SECONDS)
            val stderr   = stderrFuture.get(2, TimeUnit.SECONDS).trimEnd().take(MAX_STDERR_CHARS)
            val exitCode = process.exitValue()

            when {
                exitCode != 0 -> TestResult(
                    index = index,
                    input = input,
                    expected = expected,
                    got = stdout,
                    status = TestResult.Status.ERROR,
                    timeMs = elapsed,
                    errorMsg = "Exit code $exitCode",
                    stderr = stderr,
                )
                expected.isBlank() || outputMatches(expected, stdout, strictWhitespace, floatTolerance) -> TestResult(
                    index = index,
                    input = input,
                    expected = expected,
                    got = stdout,
                    status = TestResult.Status.PASS,
                    timeMs = elapsed,
                    stderr = stderr,
                )
                else -> TestResult(
                    index = index,
                    input = input,
                    expected = expected,
                    got = stdout,
                    status = TestResult.Status.FAIL,
                    timeMs = elapsed,
                    stderr = stderr,
                )
            }
        } catch (ex: Exception) {
            handle.attachProcess(null)
            if (handle.isCancelled) {
                TestResult(index, input, expected, "", TestResult.Status.STOPPED, System.currentTimeMillis() - start)
            } else {
                TestResult(
                    index, input, expected, "", TestResult.Status.ERROR,
                    System.currentTimeMillis() - start, ex.message ?: "Unknown error"
                )
            }
        }
    }

    // ── Matching & Helpers ─────────────────────────────────────────────────

    /**
     * Compares [expected] and [got] outputs using whitespace rules and optional numeric tolerance.
     */
    internal fun outputMatches(
        expected: String,
        got: String,
        strictWhitespace: Boolean = false,
        floatTolerance: Double? = null,
    ): Boolean {
        val normExpected = expected.replace("\r\n", "\n")
        val normGot = got.replace("\r\n", "\n")

        val exactMatch = if (strictWhitespace) {
            normExpected == normGot
        } else {
            fun normalize(s: String) = s.trim().lines().map { it.trimEnd() }.dropLastWhile { it.isEmpty() }
            normalize(normExpected) == normalize(normGot)
        }
        if (exactMatch) return true

        val tol = floatTolerance?.takeIf { it.isFinite() && it > 0.0 } ?: return false
        return matchesWithFloatTolerance(normExpected, normGot, tol)
    }

    private fun matchesWithFloatTolerance(expected: String, got: String, tolerance: Double): Boolean {
        val expLines = expected.trim().lines()
        val gotLines = got.trim().lines()
        if (expLines.size != gotLines.size) return false

        for (lineIdx in expLines.indices) {
            val expTokens = expLines[lineIdx].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val gotTokens = gotLines[lineIdx].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (expTokens.size != gotTokens.size) return false

            for (tokIdx in expTokens.indices) {
                val e = expTokens[tokIdx]
                val g = gotTokens[tokIdx]
                if (e == g) continue

                val ed = e.toDoubleOrNull()
                val gd = g.toDoubleOrNull()
                if (ed == null || gd == null || !ed.isFinite() || !gd.isFinite()) return false
                if (abs(ed - gd) > tolerance * max(1.0, abs(ed))) return false
            }
        }
        return true
    }

    /** Reads the live editor content — includes unsaved changes, safe from any thread. */
    private fun readVfsContent(vf: VirtualFile): String? = try {
        ApplicationManager.getApplication().runReadAction<String> {
            FileDocumentManager.getInstance().getDocument(vf)?.text ?: VfsUtil.loadText(vf)
        }
    } catch (ex: Exception) {
        log.warn("readVfsContent failed: ${ex.message}")
        null
    }

    /** Extracts the FQCN by scanning source text for a package declaration. */
    internal fun detectMainClass(sourceContent: String, className: String): String {
        val pkg = Regex("""^\s*package\s+([\w.]+)""", RegexOption.MULTILINE)
            .find(sourceContent)?.groupValues?.getOrNull(1)
        return if (!pkg.isNullOrBlank()) "$pkg.$className" else className
    }

    private fun resolveDefaultTimeoutMs(): Long = try {
        AppSettingsState.getInstance().defaultTimeoutMs.takeIf { it > 0 }?.toLong() ?: TEST_TIMEOUT_MS.toLong()
    } catch (_: Exception) {
        TEST_TIMEOUT_MS.toLong()
    }

    private fun resolveStrictWhitespace(): Boolean = try {
        AppSettingsState.getInstance().strictWhitespace
    } catch (_: Exception) {
        false
    }

    private fun resolveFloatTolerance(): Double? = try {
        AppSettingsState.getInstance().parsedFloatTolerance()
    } catch (_: Exception) {
        null
    }

    private fun invokeOnEdt(block: () -> Unit) {
        val app = ApplicationManager.getApplication()
        if (app != null) app.invokeLater(block) else block()
    }

    private fun resolveJavaExe(): String {
        val ext = if (isWindows()) ".exe" else ""
        val fromJavaHome = File(System.getProperty("java.home"), "bin/java$ext")
        if (fromJavaHome.exists()) return fromJavaHome.absolutePath

        val fromEnv = System.getenv("JAVA_HOME")?.let { File(it, "bin/java$ext") }
        if (fromEnv != null && fromEnv.exists()) return fromEnv.absolutePath

        return "java"
    }

    private fun resolveJavacExe(): String {
        val ext = if (isWindows()) ".exe" else ""
        val fromJavaHome = File(System.getProperty("java.home"), "bin/javac$ext")
        if (fromJavaHome.exists()) return fromJavaHome.absolutePath

        val fromEnv = System.getenv("JAVA_HOME")?.let { File(it, "bin/javac$ext") }
        if (fromEnv != null && fromEnv.exists()) return fromEnv.absolutePath

        return "javac"
    }

    private fun createTempWorkDir(prefix: String) =
        File(System.getProperty("java.io.tmpdir"), "myCPA_${prefix}_${System.currentTimeMillis()}")

    private fun isWindows() = System.getProperty("os.name", "").lowercase().contains("win")
}
