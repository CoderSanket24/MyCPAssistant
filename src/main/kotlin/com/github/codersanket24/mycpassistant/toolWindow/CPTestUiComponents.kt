package com.github.codersanket24.mycpassistant.toolWindow

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.LayoutManager
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.Scrollable
import javax.swing.SwingConstants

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

    override fun getMaximumSize(): Dimension = preferredSize

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val arc = (height.toFloat()).coerceAtMost(JBUI.scale(14).toFloat())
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
        val PASS_BORDER    = JBColor(Color(38, 166, 91, 130), Color(80, 200, 120, 115))
        val FAIL_BG        = JBColor(Color(217, 30, 24, 30),  Color(240, 80, 80, 34))
        val ERROR_BG       = JBColor(Color(230, 126, 34, 30), Color(243, 156, 18, 34))
        val TIMEOUT_BG     = JBColor(Color(180, 130, 0, 30),  Color(241, 196, 15, 34))
        val RUNNING_BG     = JBColor(Color(0, 120, 215, 30),  Color(80, 160, 240, 34))
    }
}

internal enum class ButtonVariant {
    /** Crisp 1px rounded outline with balanced inner padding at rest + hover fill. */
    FRAMED,
    /** Transparent at rest with a soft rounded pill highlight on hover/press. */
    BORDERLESS,
}

/**
 * Custom-painted JetBrains New UI button that avoids Darcula's excessive default
 * minimum width on icon buttons and guarantees symmetrical spacing between icons
 * and the outer rounded border across all DPI scales and themes.
 */
internal class StyledButton(
    text: String = "",
    icon: Icon? = null,
    tooltip: String? = null,
    private val variant: ButtonVariant = ButtonVariant.FRAMED,
    contentPadding: Insets = JBUI.insets(5, 10),
    private val fixedSize: Dimension? = null,
    private val arcDp: Int = 8,
    gapDp: Int = 6,
    private val minHeightDp: Int = 0,
) : JButton(text, icon) {

    init {
        tooltip?.let { toolTipText = it }
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusPainted = false
        isOpaque = false
        isFocusable = false
        isRolloverEnabled = true
        horizontalAlignment = SwingConstants.CENTER
        verticalAlignment = SwingConstants.CENTER
        iconTextGap = JBUI.scale(gapDp)
        margin = Insets(0, 0, 0, 0)
        border = if (fixedSize != null) {
            JBUI.Borders.empty()
        } else {
            BorderFactory.createEmptyBorder(
                contentPadding.top,
                contentPadding.left,
                contentPadding.bottom,
                contentPadding.right,
            )
        }
    }

    override fun getPreferredSize(): Dimension {
        fixedSize?.let { return Dimension(it.width, it.height) }
        val fm = getFontMetrics(font)
        val iconW = icon?.iconWidth ?: 0
        val iconH = icon?.iconHeight ?: 0
        val hasText = !text.isNullOrEmpty()
        val textW = if (hasText) fm.stringWidth(text) else 0
        val textH = if (hasText) fm.height else 0
        val gap = if (icon != null && hasText) iconTextGap else 0
        val ins = insets
        val w = iconW + gap + textW + ins.left + ins.right
        val h = maxOf(maxOf(iconH, textH) + ins.top + ins.bottom, JBUI.scale(minHeightDp))
        return Dimension(w, h)
    }

    override fun getMinimumSize(): Dimension = preferredSize

    override fun getMaximumSize(): Dimension = preferredSize

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w > 1f && h > 1f) {
                val arc = JBUI.scale(arcDp).toFloat().coerceAtMost(h)
                val m = model
                val bg: Color? = when {
                    !isEnabled -> if (variant == ButtonVariant.FRAMED) DISABLED_BG else null
                    m.isPressed -> PRESSED_BG
                    m.isRollover -> HOVER_BG
                    variant == ButtonVariant.FRAMED -> REST_BG
                    else -> null
                }
                val stroke: Color? = when {
                    !isEnabled -> if (variant == ButtonVariant.FRAMED) DISABLED_BORDER else null
                    m.isPressed || m.isRollover -> HOVER_BORDER
                    variant == ButtonVariant.FRAMED -> REST_BORDER
                    else -> null
                }
                val shape = RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, arc, arc)
                if (bg != null) {
                    g2.color = bg
                    g2.fill(shape)
                }
                if (stroke != null) {
                    g2.color = stroke
                    g2.draw(shape)
                }
            }
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }

    companion object {
        private val REST_BG         = JBColor(Color(0, 0, 0, 8),    Color(255, 255, 255, 10))
        private val HOVER_BG        = JBColor(Color(0, 0, 0, 20),   Color(255, 255, 255, 24))
        private val PRESSED_BG      = JBColor(Color(0, 0, 0, 34),   Color(255, 255, 255, 38))
        private val DISABLED_BG     = JBColor(Color(0, 0, 0, 4),    Color(255, 255, 255, 5))

        private val REST_BORDER     = JBColor.namedColor("Component.borderColor", JBColor(Color(196, 198, 204), Color(78, 81, 87)))
        private val HOVER_BORDER    = JBColor.namedColor("Component.focusedBorderColor", JBColor(Color(120, 145, 200), Color(115, 130, 160)))
        private val DISABLED_BORDER = JBColor(Color(196, 198, 204, 120), Color(78, 81, 87, 120))
    }
}

/**
 * Factory for clean, uniformly padded toolbar and card icon buttons.
 */
internal fun compactIconButton(
    icon: Icon,
    tooltip: String,
    text: String = "",
    size: Dimension? = null,
    variant: ButtonVariant = ButtonVariant.FRAMED,
    onClick: () -> Unit,
): JButton {
    val resolvedSize = if (text.isEmpty()) size ?: JBUI.size(28, 28) else null
    val padding = if (text.isEmpty()) JBUI.insets(0) else JBUI.insets(3, 8)
    val minHeight = if (text.isEmpty()) 0 else 24
    return StyledButton(
        text = text,
        icon = icon,
        tooltip = tooltip,
        variant = variant,
        contentPadding = padding,
        fixedSize = resolvedSize,
        arcDp = 7,
        gapDp = 5,
        minHeightDp = minHeight,
    ).apply {
        addActionListener { onClick() }
    }
}

/**
 * Factory for primary framed action buttons (`Run All`, `Add Test Case`, etc.).
 */
internal fun primaryActionButton(
    text: String,
    icon: Icon,
    tooltip: String,
    onClick: () -> Unit,
): JButton = StyledButton(
    text = text,
    icon = icon,
    tooltip = tooltip,
    variant = ButtonVariant.FRAMED,
    contentPadding = JBUI.insets(5, 11),
    arcDp = 8,
    gapDp = 6,
    minHeightDp = 28,
).apply {
    addActionListener { onClick() }
}

/**
 * FlowLayout subclass that wraps visible children cleanly onto multiple rows
 * without adding extra outer edge gaps, guaranteeing a 1:1 match between
 * [preferredLayoutSize] and [layoutContainer].
 */
internal class WrapLayout(
    align: Int = LEFT,
    hgap: Int = JBUI.scale(6),
    vgap: Int = JBUI.scale(4),
    private val widthHintProvider: () -> Int = { 0 },
) : FlowLayout(align, hgap, vgap) {

    private data class PlacedRow(
        val items: MutableList<Pair<Component, Dimension>> = mutableListOf(),
        var width: Int = 0,
        var height: Int = 0,
    )

    override fun preferredLayoutSize(target: Container): Dimension = layoutSize(target, preferred = true)

    override fun minimumLayoutSize(target: Container): Dimension {
        val dim = layoutSize(target, preferred = false)
        dim.width = (dim.width - (hgap + 1)).coerceAtLeast(0)
        return dim
    }

    override fun layoutContainer(target: Container) {
        synchronized(target.treeLock) {
            if (target.width <= 0) return
            val insets = target.insets
            val maxWidth = (target.width - insets.left - insets.right).coerceAtLeast(1)
            val rows = packRows(target, maxWidth, preferred = true)
            var y = insets.top

            rows.forEachIndexed { rowIdx, row ->
                if (rowIdx > 0) y += vgap
                var x = when (alignment) {
                    RIGHT, TRAILING -> insets.left + (maxWidth - row.width).coerceAtLeast(0)
                    CENTER -> insets.left + (maxWidth - row.width).coerceAtLeast(0) / 2
                    else -> insets.left
                }
                row.items.forEachIndexed { idx, (comp, d) ->
                    if (idx > 0) x += hgap
                    val w = minOf(d.width, maxWidth)
                    val compY = y + (row.height - d.height) / 2
                    comp.setBounds(x, compY, w, d.height)
                    x += w
                }
                y += row.height
            }
        }
    }

    private fun layoutSize(target: Container, preferred: Boolean): Dimension {
        synchronized(target.treeLock) {
            val hint = widthHintProvider()
            val targetWidth = if (hint > 0) hint else Int.MAX_VALUE
            val insets = target.insets
            val maxWidth = (targetWidth - insets.left - insets.right).coerceAtLeast(1)
            val rows = packRows(target, maxWidth, preferred)
            if (rows.isEmpty()) return Dimension(0, 0)

            var maxRowW = 0
            var totalH = 0
            rows.forEachIndexed { idx, row ->
                maxRowW = maxOf(maxRowW, row.width)
                if (idx > 0) totalH += vgap
                totalH += row.height
            }
            return Dimension(
                maxRowW + insets.left + insets.right,
                totalH + insets.top + insets.bottom,
            )
        }
    }

    private fun packRows(target: Container, maxWidth: Int, preferred: Boolean): List<PlacedRow> {
        val rows = mutableListOf<PlacedRow>()
        var current = PlacedRow()
        for (i in 0 until target.componentCount) {
            val m = target.getComponent(i)
            if (!m.isVisible) continue
            val d = if (preferred) m.preferredSize else m.minimumSize
            val needed = if (current.items.isNotEmpty()) current.width + hgap + d.width else d.width
            if (needed > maxWidth && current.items.isNotEmpty()) {
                rows.add(current)
                current = PlacedRow()
                current.items.add(m to d)
                current.width = minOf(d.width, maxWidth)
                current.height = d.height
            } else {
                current.items.add(m to d)
                current.width = needed
                current.height = maxOf(current.height, d.height)
            }
        }
        if (current.items.isNotEmpty()) {
            rows.add(current)
        }
        return rows
    }
}

/**
 * Two-slot responsive row placing [left] and [right] horizontally on a single line
 * while space permits, and wrapping [right] cleanly onto a second line below [left]
 * when the container narrows.
 */
internal class ResponsiveSplitRow(
    private val left: Component,
    private val right: Component,
    private val hGap: Int = JBUI.scale(8),
    private val vGap: Int = JBUI.scale(6),
    private val widthHintProvider: () -> Int = { 0 },
) : JPanel() {

    init {
        isOpaque = false
        layout = SplitRowLayout()
        add(left)
        add(right)
    }

    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)

    private fun resolveAvailableWidth(): Int {
        val hint = widthHintProvider()
        val raw = if (hint > 0) hint else width
        return if (raw > 0) (raw - insets.left - insets.right).coerceAtLeast(1) else 0
    }

    private inner class SplitRowLayout : LayoutManager {
        override fun addLayoutComponent(name: String?, comp: Component?) {}
        override fun removeLayoutComponent(comp: Component?) {}

        override fun preferredLayoutSize(parent: Container): Dimension = computeSize(parent, preferred = true)

        override fun minimumLayoutSize(parent: Container): Dimension {
            val lMin = if (left.isVisible) left.minimumSize else Dimension(0, 0)
            val rMin = if (right.isVisible) right.minimumSize else Dimension(0, 0)
            val w = maxOf(lMin.width, rMin.width) + parent.insets.left + parent.insets.right
            val h = computeSize(parent, preferred = true).height
            return Dimension(w, h)
        }

        private fun computeSize(parent: Container, preferred: Boolean): Dimension {
            val ins = parent.insets
            val lVisible = left.isVisible
            val rVisible = right.isVisible
            val lDim = if (lVisible) (if (preferred) left.preferredSize else left.minimumSize) else Dimension(0, 0)
            val rDim = if (rVisible) (if (preferred) right.preferredSize else right.minimumSize) else Dimension(0, 0)
            val avail = resolveAvailableWidth()

            return when {
                !lVisible && !rVisible -> Dimension(ins.left + ins.right, ins.top + ins.bottom)
                !rVisible -> Dimension(lDim.width + ins.left + ins.right, lDim.height + ins.top + ins.bottom)
                !lVisible -> Dimension(rDim.width + ins.left + ins.right, rDim.height + ins.top + ins.bottom)
                avail <= 0 || lDim.width + hGap + rDim.width <= avail -> {
                    Dimension(
                        lDim.width + hGap + rDim.width + ins.left + ins.right,
                        maxOf(lDim.height, rDim.height) + ins.top + ins.bottom,
                    )
                }
                else -> {
                    Dimension(
                        maxOf(lDim.width, rDim.width) + ins.left + ins.right,
                        lDim.height + vGap + rDim.height + ins.top + ins.bottom,
                    )
                }
            }
        }

        override fun layoutContainer(parent: Container) {
            if (parent.width <= 0) return
            val ins = parent.insets
            val avail = (parent.width - ins.left - ins.right).coerceAtLeast(1)
            val lVisible = left.isVisible
            val rVisible = right.isVisible
            val lDim = if (lVisible) left.preferredSize else Dimension(0, 0)
            val rDim = if (rVisible) right.preferredSize else Dimension(0, 0)

            when {
                !lVisible && !rVisible -> Unit
                !rVisible -> {
                    val w = minOf(lDim.width, avail)
                    left.setBounds(ins.left, ins.top, w, lDim.height)
                }
                !lVisible -> {
                    val w = minOf(rDim.width, avail)
                    right.setBounds(ins.left + (avail - w).coerceAtLeast(0), ins.top, w, rDim.height)
                }
                lDim.width + hGap + rDim.width <= avail -> {
                    val rowH = maxOf(lDim.height, rDim.height)
                    val rW = minOf(rDim.width, avail)
                    val lW = minOf(lDim.width, (avail - rW - hGap).coerceAtLeast(0))
                    val lY = ins.top + (rowH - lDim.height) / 2
                    val rY = ins.top + (rowH - rDim.height) / 2
                    left.setBounds(ins.left, lY, lW, lDim.height)
                    right.setBounds(ins.left + avail - rW, rY, rW, rDim.height)
                }
                else -> {
                    val lW = minOf(lDim.width, avail)
                    val rW = minOf(rDim.width, avail)
                    left.setBounds(ins.left, ins.top, lW, lDim.height)
                    right.setBounds(
                        ins.left + (avail - rW).coerceAtLeast(0),
                        ins.top + lDim.height + vGap,
                        rW,
                        rDim.height,
                    )
                }
            }
        }
    }
}

/**
 * Responsive footer layout holding a left status pill, a centered primary button,
 * and a right-aligned icon button. Stays on a single vertically centered row when
 * wide enough, and wraps the status pill cleanly onto a second row when narrow.
 */
internal class ResponsiveFooterPanel(
    private val leftStatus: JComponent,
    private val centerAction: JComponent,
    private val rightAction: JComponent,
    private val hGap: Int = JBUI.scale(8),
    private val vGap: Int = JBUI.scale(6),
    private val widthHintProvider: () -> Int = { 0 },
) : JPanel() {

    init {
        isOpaque = false
        layout = FooterLayout()
        add(leftStatus)
        add(centerAction)
        add(rightAction)
    }

    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)

    private fun resolveAvailableWidth(): Int {
        val hint = widthHintProvider()
        val raw = if (hint > 0) hint else width
        return if (raw > 0) (raw - insets.left - insets.right).coerceAtLeast(1) else 0
    }

    private inner class FooterLayout : LayoutManager {
        override fun addLayoutComponent(name: String?, comp: Component?) {}
        override fun removeLayoutComponent(comp: Component?) {}

        override fun preferredLayoutSize(parent: Container): Dimension = computeSize(parent)

        override fun minimumLayoutSize(parent: Container): Dimension {
            val ins = parent.insets
            val minW = maxOf(centerAction.minimumSize.width + hGap + rightAction.minimumSize.width, leftStatus.minimumSize.width)
            return Dimension(minW + ins.left + ins.right, computeSize(parent).height)
        }

        private fun computeSize(parent: Container): Dimension {
            val ins = parent.insets
            val lPref = if (leftStatus.isVisible) leftStatus.preferredSize else Dimension(0, 0)
            val cPref = centerAction.preferredSize
            val rPref = rightAction.preferredSize
            val avail = resolveAvailableWidth()
            val singleRowW = (if (leftStatus.isVisible) lPref.width + hGap else 0) + cPref.width + hGap + rPref.width

            return if (avail <= 0 || !leftStatus.isVisible || singleRowW <= avail) {
                Dimension(
                    singleRowW + ins.left + ins.right,
                    maxOf(lPref.height, cPref.height, rPref.height) + ins.top + ins.bottom,
                )
            } else {
                val row1H = maxOf(cPref.height, rPref.height)
                Dimension(
                    maxOf(cPref.width + hGap + rPref.width, lPref.width) + ins.left + ins.right,
                    row1H + vGap + lPref.height + ins.top + ins.bottom,
                )
            }
        }

        override fun layoutContainer(parent: Container) {
            if (parent.width <= 0) return
            val ins = parent.insets
            val avail = (parent.width - ins.left - ins.right).coerceAtLeast(1)
            val lVisible = leftStatus.isVisible
            val lPref = if (lVisible) leftStatus.preferredSize else Dimension(0, 0)
            val cPref = centerAction.preferredSize
            val rPref = rightAction.preferredSize
            val singleRowW = (if (lVisible) lPref.width + hGap else 0) + cPref.width + hGap + rPref.width

            if (!lVisible || singleRowW <= avail) {
                val rowH = maxOf(lPref.height, cPref.height, rPref.height)
                val rW = minOf(rPref.width, avail)
                val rX = ins.left + avail - rW
                val rY = ins.top + (rowH - rPref.height) / 2
                rightAction.setBounds(rX, rY, rW, rPref.height)

                var minCenterX = ins.left
                if (lVisible) {
                    val lW = minOf(lPref.width, (rX - hGap - ins.left).coerceAtLeast(0))
                    val lY = ins.top + (rowH - lPref.height) / 2
                    leftStatus.setBounds(ins.left, lY, lW, lPref.height)
                    minCenterX = ins.left + lW + hGap
                }

                val maxCenterRight = (rX - hGap).coerceAtLeast(minCenterX)
                val cW = minOf(cPref.width, (maxCenterRight - minCenterX).coerceAtLeast(0))
                val idealCenterX = ins.left + (avail - cW) / 2
                val cX = idealCenterX.coerceIn(minCenterX, (maxCenterRight - cW).coerceAtLeast(minCenterX))
                val cY = ins.top + (rowH - cPref.height) / 2
                centerAction.setBounds(cX, cY, cW, cPref.height)
            } else {
                val row1H = maxOf(cPref.height, rPref.height)
                val rW = minOf(rPref.width, avail)
                val rX = ins.left + avail - rW
                val rY = ins.top + (row1H - rPref.height) / 2
                rightAction.setBounds(rX, rY, rW, rPref.height)

                val maxCW = (avail - rW - hGap).coerceAtLeast(0)
                val cW = minOf(cPref.width, maxCW)
                val cX = ins.left + (maxCW - cW) / 2
                val cY = ins.top + (row1H - cPref.height) / 2
                centerAction.setBounds(cX, cY, cW, cPref.height)

                val lW = minOf(lPref.width, avail)
                val lY = ins.top + row1H + vGap
                leftStatus.setBounds(ins.left, lY, lW, lPref.height)
            }
        }
    }
}

/**
 * Vertical BoxLayout-compatible container implementing [Scrollable] so cards inside
 * a [com.intellij.ui.components.JBScrollPane] always track the viewport width and
 * never clip horizontally.
 */
internal open class ScrollableVerticalPanel : JPanel(), Scrollable {
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    override fun getScrollableUnitIncrement(
        visibleRect: java.awt.Rectangle?,
        orientation: Int,
        direction: Int,
    ): Int = JBUI.scale(16)

    override fun getScrollableBlockIncrement(
        visibleRect: java.awt.Rectangle?,
        orientation: Int,
        direction: Int,
    ): Int = (visibleRect?.height ?: JBUI.scale(100)).coerceAtLeast(JBUI.scale(48))

    override fun getScrollableTracksViewportWidth(): Boolean = true

    override fun getScrollableTracksViewportHeight(): Boolean = false
}

/**
 * Single-row non-wrapping horizontal panel with zero extra outer gaps and
 * vertical centering, avoiding FlowLayout's edge padding and WrapLayout's
 * narrow-width lock-in inside [ResponsiveSplitRow].
 */
internal class HorizontalRowPanel(
    private val hGap: Int = JBUI.scale(4),
    private val rightAligned: Boolean = false,
) : JPanel() {

    init {
        isOpaque = false
        layout = RowLayout()
    }

    private inner class RowLayout : LayoutManager {
        override fun addLayoutComponent(name: String?, comp: Component?) {}
        override fun removeLayoutComponent(comp: Component?) {}

        override fun preferredLayoutSize(parent: Container): Dimension = measure(parent, preferred = true)

        override fun minimumLayoutSize(parent: Container): Dimension {
            val d = measure(parent, preferred = false)
            return Dimension(minOf(d.width, JBUI.scale(40)), d.height)
        }

        private fun measure(parent: Container, preferred: Boolean): Dimension {
            val ins = parent.insets
            var w = 0
            var h = 0
            var visibleCount = 0
            for (i in 0 until parent.componentCount) {
                val c = parent.getComponent(i)
                if (!c.isVisible) continue
                val d = if (preferred) c.preferredSize else c.minimumSize
                if (visibleCount > 0) w += hGap
                w += d.width
                h = maxOf(h, d.height)
                visibleCount++
            }
            return Dimension(w + ins.left + ins.right, h + ins.top + ins.bottom)
        }

        override fun layoutContainer(parent: Container) {
            if (parent.width <= 0) return
            val ins = parent.insets
            val avail = (parent.width - ins.left - ins.right).coerceAtLeast(1)
            val rowH = (parent.height - ins.top - ins.bottom).coerceAtLeast(1)
            val totalPref = preferredLayoutSize(parent).width - ins.left - ins.right

            var x = if (rightAligned && totalPref < avail) {
                ins.left + (avail - totalPref)
            } else {
                ins.left
            }
            val rightLimit = ins.left + avail
            for (i in 0 until parent.componentCount) {
                val c = parent.getComponent(i)
                if (!c.isVisible) continue
                val d = c.preferredSize
                val w = minOf(d.width, (rightLimit - x).coerceAtLeast(0))
                val y = ins.top + (rowH - d.height) / 2
                c.setBounds(x, y, w, d.height)
                x += w + hGap
            }
        }
    }
}

/**
 * Recursively invalidates a container subtree so cached [Component.getPreferredSize]
 * and BoxLayout [javax.swing.SizeRequirements] are recomputed cleanly on resize.
 */
internal fun invalidateContainerTree(root: Container) {
    root.invalidate()
    for (i in 0 until root.componentCount) {
        val child = root.getComponent(i)
        if (child is Container) {
            invalidateContainerTree(child)
        } else {
            child.invalidate()
        }
    }
}
