package com.github.codersanket24.mycpassistant.runner

/**
 * Formats Java solution source code for clipboard submission to online judges.
 */
object CopyCodeFormatter {

    private val PACKAGE_LINE_REGEX = Regex("""(?m)^\s*package\s+[\w.]+\s*;\s*\r?\n?""")
    private val GENERIC_PUBLIC_CLASS_REGEX = Regex("""\b(public\s+(?:final\s+)?class\s+)([A-Za-z_][A-Za-z0-9_$]*)\b""")

    /**
     * Prepares [sourceCode] for submission.
     *
     * When [asMainClass] is `true`, removes any `package ...;` declaration and renames
     * the top-level `public class` (matching [originalClassName] if present, otherwise the first
     * `public class`) to `Main`, which judges such as AtCoder, CSES, and CodeChef expect.
     */
    fun prepareForSubmission(
        sourceCode: String,
        asMainClass: Boolean,
        originalClassName: String? = null,
    ): String {
        if (!asMainClass) return sourceCode

        val withoutPackage = PACKAGE_LINE_REGEX.replaceFirst(sourceCode, "")
            .replace(Regex("""^\r?\n+"""), "")

        val trimmedOriginal = originalClassName?.trim().orEmpty()
        if (trimmedOriginal.isNotEmpty() && trimmedOriginal != "Main") {
            val namedClassRegex = Regex("""\b(public\s+(?:final\s+)?class\s+)${Regex.escape(trimmedOriginal)}\b""")
            if (namedClassRegex.containsMatchIn(withoutPackage)) {
                return namedClassRegex.replaceFirst(withoutPackage, "$1Main")
            }
        }

        return GENERIC_PUBLIC_CLASS_REGEX.replaceFirst(withoutPackage, "$1Main")
    }
}
