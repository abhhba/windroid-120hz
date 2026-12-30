package run.w10m.app

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout

/** Let an inward swipe start beside the camera or in the letterbox, without turning a tap on
 * empty space into a Windows button press. Ordinary touches go directly to the child surface. */
@SuppressLint("ViewConstructor")
internal class PhoneViewport(private val screen: Screen) : FrameLayout(screen.context) {
    var running = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var fromTop = false
    private var entered = false
    private var watching = false
    private var startX = 0f

    init {
        addView(screen, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = !running

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            fromTop = event.y < screen.top
            startX = event.x - screen.left
            entered = false
            watching = running && (fromTop || event.y >= screen.bottom) && startX >= 0 && startX < screen.width
            return watching
        }
        if (!watching) return false
        if (!running || action == MotionEvent.ACTION_CANCEL || event.pointerCount != 1) {
            if (entered) screen.cancelTouches()
            watching = false
            return true
        }
        val y = event.y - screen.top
        if (!entered && (if (fromTop) y else screen.height - y) > slop) {
            entered = true
            val down = MotionEvent.obtain(event)
            down.action = MotionEvent.ACTION_DOWN
            down.setLocation(startX, if (fromTop) 0f else screen.height.toFloat())
            screen.dispatchTouchEvent(down)
            down.recycle()
        }
        if (entered) {
            val copy = MotionEvent.obtain(event)
            copy.offsetLocation(-screen.left.toFloat(), -screen.top.toFloat())
            screen.dispatchTouchEvent(copy)
            copy.recycle()
        }
        if (action == MotionEvent.ACTION_UP) watching = false
        return true
    }
}
