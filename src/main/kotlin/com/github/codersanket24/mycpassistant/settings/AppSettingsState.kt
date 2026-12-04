package com.github.codersanket24.mycpassistant.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/**
 * Application-level persistent state for MyCPAssistant.
 *
 * All fields are plain `var` properties (required by the XML serializer).
 * Defaults are intentionally conservative so the plugin works out of the box.
 *
 * Storage: `<IDE config dir>/options/MyCPAssistant.xml`
 */
@Service(Service.Level.APP)
@State(
    name = "MyCPAssistantSettings",
    storages = [Storage("MyCPAssistant.xml")],
)
class AppSettingsState : PersistentStateComponent<AppSettingsState> {

    // ── Configurable fields ────────────────────────────────────────────────

    /** Relative path inside the project where solution source files are created. */
    var outputDirectory: String = "."

    /**
     * Relative path inside the project where all test cases are stored.
     * Keeps the solution directory clean and uncluttered.
     */
    var testCasesDirectory: String = ".cptests"

    /** TCP port that the embedded HTTP server listens on. */
    var listenerPort: Int = 27121

    /**
     * File extension for generated solution files.
     * Supported values: ".java", ".kt", ".cpp"
     */
    var fileExtension: String = ".java"

    /** Default per-test timeout in milliseconds when a problem has no metadata time limit. */
    var defaultTimeoutMs: Int = 5000

    /** When true, compares expected and actual output without trimming whitespace differences. */
    var strictWhitespace: Boolean = false

    /** Optional floating-point tolerance (e.g. "1e-6"). Blank disables numeric tolerance matching. */
    var floatTolerance: String = ""

    /** When true, the Copy button strips `package ...;` and renames the public class to `Main`. */
    var copyAsMain: Boolean = false

    /** When true, passing cards auto-collapse after a batch run with multiple test cases. */
    var autoCollapsePassed: Boolean = false

    /**
     * Multi-line code template written to the generated solution file.
     *
     * Supported placeholders:
     *  - `${PROBLEM_NAME}`  – sanitised class/file name derived from the problem title
     *  - `${DATE}`          – current date in yyyy-MM-dd format
     *  - `${TIME_LIMIT}`    – time limit in milliseconds
     *  - `${MEMORY_LIMIT}`  – memory limit in megabytes
     *  - `${URL}`           – problem URL
     *  - `${GROUP}`         – contest / problem group
     */
    var codeTemplate: String = DEFAULT_TEMPLATE

    // ── PersistentStateComponent ───────────────────────────────────────────

    override fun getState(): AppSettingsState = this

    override fun loadState(state: AppSettingsState) {
        outputDirectory    = state.outputDirectory.ifBlank { "." }
        testCasesDirectory = state.testCasesDirectory.ifBlank { ".cptests" }
        listenerPort       = state.listenerPort
        fileExtension      = state.fileExtension
        defaultTimeoutMs   = state.defaultTimeoutMs.takeIf { it > 0 } ?: 5000
        strictWhitespace   = state.strictWhitespace
        floatTolerance     = state.floatTolerance
        copyAsMain         = state.copyAsMain
        autoCollapsePassed = state.autoCollapsePassed
        codeTemplate       = state.codeTemplate
    }

    /** Parses [floatTolerance] if set to a positive finite double, otherwise returns null. */
    fun parsedFloatTolerance(): Double? {
        val raw = floatTolerance.trim()
        if (raw.isEmpty()) return null
        val parsed = raw.toDoubleOrNull() ?: return null
        return parsed.takeIf { it.isFinite() && it > 0.0 }
    }

    // ── Companion ──────────────────────────────────────────────────────────

    companion object {
        /** Retrieve the singleton instance from the application service container. */
        fun getInstance(): AppSettingsState =
            ApplicationManager.getApplication().getService(AppSettingsState::class.java)

        val DEFAULT_TEMPLATE = """
            import java.util.Scanner;

            /**
             * Problem : ${'$'}{PROBLEM_NAME}
             * Group   : ${'$'}{GROUP}
             * URL     : ${'$'}{URL}
             * Limits  : ${'$'}{TIME_LIMIT} ms / ${'$'}{MEMORY_LIMIT} MB
             * Date    : ${'$'}{DATE}
             */
            public class ${'$'}{PROBLEM_NAME} {
                public static void main(String[] args) {
                    Scanner sc = new Scanner(System.in);
                    // TODO: solve
                }
            }
        """.trimIndent()
    }
}
