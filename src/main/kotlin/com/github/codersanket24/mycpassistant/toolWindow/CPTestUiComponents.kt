package com.github.codersanket24.mycpassistant.toolWindow

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import javax.swing.Icon
import javax.swing.JButton

/**
 * Rounded pill badge label with theme-aware tinted fill and subtle border,
 * styled for JetBrains New UI.
 */
internal class PillLabel(
    text: String = "",
    private var pillBackground: Color = NEUTRAL_BG,
    private var pillBorder: Color = NEUTRAL_BORDER,
) : JBLabel(text) {

    init {
        isOpaque = false
        border = JBUI.Borders.empty(2, 8)
    }

    fun applyStyle(text: String, foreground: Color, background: Color, border: Color = background) {
        this.text = text
        this.foreground = foreground
        this.pillBackground = background
        this.pillBorder = border
        revalidate()
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = (height.toFloat()).coerceAtMost(14f)
            val rect = RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, arc, arc)
            g2.color = pillBackground
            g2.fill(rect)
            g2.color = pillBorder
            g2.draw(rect)
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }

    companion object {
        val NEUTRAL_BG     = JBColor(Color(110, 118, 129, 28), Color(139, 148, 158, 34))
        val NEUTRAL_BORDER = JBColor(Color(110, 118, 129, 70), Color(139, 148, 158, 70))

        val PASS_BG        = JBColor(Color(38, 166, 91, 30),  Color(80, 200, 120, 34))
        val FAIL_BG        = JBColor(Color(217, 30, 24, 30),  Color(240, 80, 80, 34))
        val ERROR_BG       = JBColor(Color(230, 126, 34, 30), Color(243, 156, 18, 34))
        val TIMEOUT_BG     = JBColor(Color(180, 130, 0, 30),  Color(241, 196, 15, 34))
        val RUNNING_BG     = JBColor(Color(0, 120, 215, 30),  Color(80, 160, 240, 34))
    }
}

/**
 * Factory for clean, borderless toolbar/card icon buttons.
 */
internal fun compactIconButton(
    icon: Icon,
    tooltip: String,
    text: String = "",
    size: Dimension? = null,
    onClick: () -> Unit,
): JButton = JButton(text, icon).apply {
    toolTipText = tooltip
    isFocusPainted = false
    isFocusable = false
    margin = Insets(1, 5, 1, 5)
    size?.let { preferredSize = it }
    addActionListener { onClick() }
}
