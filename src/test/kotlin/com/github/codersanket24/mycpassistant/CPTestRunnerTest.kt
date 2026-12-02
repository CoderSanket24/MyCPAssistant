package com.github.codersanket24.mycpassistant

import com.github.codersanket24.mycpassistant.model.ProblemData
import com.github.codersanket24.mycpassistant.model.ProblemMetadata
import com.github.codersanket24.mycpassistant.runner.CPTestRunner
import com.github.codersanket24.mycpassistant.runner.TestResult
import com.github.codersanket24.mycpassistant.settings.AppSettingsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CPTestRunnerTest {

    @Test
    fun testOutputMatchesTrimmedWhitespace() {
        assertTrue(CPTestRunner.outputMatches("YES\n42", "  YES  \r\n42   \r\n\r\n"))
        assertFalse(CPTestRunner.outputMatches("YES\n42", "NO\n42"))
    }

    @Test
    fun testOutputMatchesStrictWhitespace() {
        assertTrue(CPTestRunner.outputMatches("YES\n42", "YES\r\n42", strictWhitespace = true))
        assertFalse(CPTestRunner.outputMatches("YES\n42", "YES \n42", strictWhitespace = true))
        assertFalse(CPTestRunner.outputMatches("YES\n42", "YES\n42\n", strictWhitespace = true))
    }

    @Test
    fun testOutputMatchesFloatTolerance() {
        assertTrue(CPTestRunner.outputMatches("3.1415926", "3.141593", floatTolerance = 1e-6))
        assertTrue(CPTestRunner.outputMatches("Case 1: 1000000.0", "Case 1: 1000000.5", floatTolerance = 1e-6))
        assertFalse(CPTestRunner.outputMatches("3.14", "3.15", floatTolerance = 1e-6))
        assertFalse(CPTestRunner.outputMatches("3.14", "NaN", floatTolerance = 1e-6))
        assertFalse(CPTestRunner.outputMatches("YES 1.0", "NO 1.0", floatTolerance = 1e-6))
    }

    @Test
    fun testParsedFloatTolerance() {
        val state = AppSettingsState()
        assertNull(state.parsedFloatTolerance())

        state.floatTolerance = "1e-6"
        assertEquals(1e-6, state.parsedFloatTolerance()!!, 1e-12)

        state.floatTolerance = "abc"
        assertNull(state.parsedFloatTolerance())

        state.floatTolerance = "-0.01"
        assertNull(state.parsedFloatTolerance())

        state.floatTolerance = "0"
        assertNull(state.parsedFloatTolerance())
    }

    @Test
    fun testProblemMetadataFromProblemData() {
        val problem = ProblemData(
            name = "A. Watermelon",
            group = "Codeforces Round 4",
            url = "https://codeforces.com/problemset/problem/4/A",
            timeLimit = 1000L,
            memoryLimit = 64,
        )
        val meta = ProblemMetadata.from(problem)
        assertEquals("A. Watermelon", meta.name)
        assertEquals("Codeforces Round 4", meta.group)
        assertEquals("https://codeforces.com/problemset/problem/4/A", meta.url)
        assertEquals(1000L, meta.timeLimit)
        assertEquals(64, meta.memoryLimit)
    }

    @Test
    fun testDetectMainClass() {
        assertEquals("Solution", CPTestRunner.detectMainClass("public class Solution {}", "Solution"))
        assertEquals(
            "cf.round4.Watermelon",
            CPTestRunner.detectMainClass("package cf.round4;\npublic class Watermelon {}", "Watermelon")
        )
    }

    @Test
    fun testStoppedStatusLabel() {
        assertEquals("STOPPED", TestResult.Status.STOPPED.label)
    }
}
