package com.github.codersanket24.mycpassistant

import com.github.codersanket24.mycpassistant.runner.CopyCodeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyCodeFormatterTest {

    @Test
    fun testRawCopyPreservesPackageAndClassName() {
        val src = """
            package cf.round4;

            public class Watermelon {
                public static void main(String[] args) {}
            }
        """.trimIndent()
        assertEquals(src, CopyCodeFormatter.prepareForSubmission(src, asMainClass = false, originalClassName = "Watermelon"))
    }

    @Test
    fun testAsMainClassStripsPackageAndRenamesPublicClassPreservingInnerClasses() {
        val src = """
            package cp.contest123;

            import java.util.*;

            public class ProblemA {
                static class Pair { int x, y; }
                public static void main(String[] args) {}
            }
        """.trimIndent()

        val formatted = CopyCodeFormatter.prepareForSubmission(src, asMainClass = true, originalClassName = "ProblemA")
        assertFalse("Package line should be removed", formatted.contains("package cp.contest123"))
        assertTrue(formatted.startsWith("import java.util.*;"))
        assertTrue(formatted.contains("public class Main {"))
        assertTrue("Inner static class must remain untouched", formatted.contains("static class Pair"))
    }

    @Test
    fun testAsMainClassHandlesFinalAndFallbackWithoutOriginalName() {
        val src = """
            import java.io.*;
            public final class TwoSum {
                public static void main(String[] args) {}
            }
        """.trimIndent()

        val formatted = CopyCodeFormatter.prepareForSubmission(src, asMainClass = true)
        assertTrue(formatted.contains("public final class Main {"))
    }
}
