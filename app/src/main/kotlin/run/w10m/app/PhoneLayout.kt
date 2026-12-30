package run.w10m.app

import kotlin.math.roundToInt

/** A panel stays fixed for the lifetime of a Windows session, even in multi-window mode. */
internal object PhoneLayout {
    // 60 Hz is the safe guest clock even on a fixed-rate Android display.
    fun supportedRates(rates: List<Float>): List<Int> = listOf(60, 90, 120).filter { hz ->
        hz == 60 || rates.any { kotlin.math.abs(it - hz) < 0.5f }
    }

    enum class Panel(val w: Int, val h: Int, val top: Int = 0) {
        STOCK(1440, 2560),
        EDGE(1272, 2772),
        // PLK110: the two top corners have radius 176, the camera region ends at y=141.
        ROUND(1272, 2772 - 176, 176),
    }
    enum class Mode(val panel: Panel = Panel.STOCK) {
        ROUND(Panel.ROUND), EDGE(Panel.EDGE), FIT, SAFE, FULL
    }
    const val MODE = "phonePanelMode"
    const val EDGE_START = "edgeStart"

    /** Space available after insets. Only the two explicit stretching options use separate scales. */
    fun size(width: Int, height: Int, fill: Boolean, panel: Panel): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 0 to 0
        val w = panel.w
        val h = panel.h
        val ratio = height.toDouble() / width
        // A folded phone may open into a tablet, or be put in split screen while running.
        if (panel == Panel.STOCK && fill && ratio in h.toDouble() / w..2.5) return width to height
        val scale = minOf(width.toDouble() / w, height.toDouble() / h)
        return (w * scale).roundToInt().coerceAtLeast(1) to (h * scale).roundToInt().coerceAtLeast(1)
    }

    /** Each axis has its own scale in fill mode. MotionEvent can go outside the view mid-swipe. */
    fun pixel(position: Float, span: Int, pixels: Int): Int =
        (position * pixels / span.coerceAtLeast(1)).toInt().coerceIn(0, pixels - 1)
}
