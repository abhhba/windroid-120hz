package run.w10m.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewConfiguration
import android.view.WindowInsets
import java.nio.ByteBuffer
import kotlin.math.abs

/** Shows the kernel's screen and gives it the touches. */
class Screen(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    /** Whether the view is there to be drawn on. */
    var onSeen: (Boolean) -> Unit = {}
    var onTouch: (ms: Long, fingers: List<String>) -> Unit = { _, _ -> }
    var onEdge: (right: Boolean) -> Unit = {}
    var edgeStart = false
        set(value) {
            if (field == value) return
            field = value
            updateGestureArea()
        }
    private var side: Boolean? = null
    private var tracking = false
    private var rightCancelledAt = 0L
    private var beganOnRight = false
    var fillPhone = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }
    internal var panel = PhoneLayout.Panel.STOCK
        set(value) {
            if (field == value) return
            field = value
            holder.setFixedSize(value.w, value.h)
            requestLayout()
        }
    private val contacts = mutableMapOf<Int, Pair<Int, Int>>()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var pending: MotionEvent? = null
    private val press = Runnable { sendPending(false) }

    private val thread = HandlerThread("screen").apply { start() }
    private val handler = Handler(thread.looper)
    /** The surface as `Native` knows it, 0 without one. Of `holder`. */
    private var window = 0L
    @Volatile private var frame: Frame? = null
    /** What has changed since it was drawn last; empty: nothing, and nobody is about to draw. Its own lock. */
    private val changed = Rect()
    private val stats = Stats()
    var requestedHz = 0
        set(value) {
            if (field == value) return
            field = value
            applyFrameRate()
        }

    private fun applyFrameRate() {
        val target = holder.surface
        if (target.isValid) {
            try {
                target.setFrameRate(requestedHz.toFloat(), android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    android.view.Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
            } catch (_: IllegalStateException) {
                // A replacement surface receives the request in surfaceChanged.
            }
        }
    }

    init {
        holder.setFixedSize(panel.w, panel.h)
        holder.setFormat(PixelFormat.RGBX_8888)
        holder.addCallback(this)
        isFocusable = true
    }

    /** The frame is new, or this part of it has changed. From any thread; changes that come faster than the display are drawn once. */
    fun show(f: Frame, part: Rect? = null) {
        frame = f
        synchronized(changed) {
            val idle = changed.isEmpty
            if (part == null) changed.set(0, 0, f.width, f.height) else changed.union(part)
            if (idle && !changed.isEmpty) handler.post(::draw)
        }
    }

    /** As large as the parent allows in the shape of the phone's screen. */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val (w, h) = MeasureSpec.getSize(widthSpec) to MeasureSpec.getSize(heightSpec)
        val (sw, sh) = PhoneLayout.size(w, h, fillPhone, panel)
        setMeasuredDimension(sw, sh)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cancelTouches()
        updateGestureArea()
    }

    /** Keep a thumb-sized region on each side for direct navigation. Android retains its
     * mandatory gestures and all other edge areas, including both corners. */
    fun updateGestureArea() {
        val density = resources.displayMetrics.density
        val area = minOf(height, (180 * density).toInt())
        val top = (height * 0.55f - area / 2f).toInt().coerceIn(0, height - area)
        val margin = minOf(width / 4, (24 * density).toInt())
        val rects = if (edgeStart && area > 0 && margin > 0) listOf(
            Rect(0, top, margin, top + area), Rect(width - margin, top, width, top + area)
        ) else emptyList()
        if (rects != systemGestureExclusionRects) systemGestureExclusionRects = rects
    }

    /** A focus or surface change does not always deliver ACTION_CANCEL. End the old gesture exactly once. */
    fun cancelTouches() {
        beganOnRight = false
        side = null
        tracking = false
        removeCallbacks(press)
        pending?.recycle()
        pending = null
        if (contacts.isEmpty()) return
        val cancelled = contacts.map { (id, point) -> "$id c ${point.first} ${point.second}" }
        contacts.clear()
        onTouch(android.os.SystemClock.uptimeMillis(), cancelled)
    }

    private fun draw() {
        val part = synchronized(changed) { Rect(changed).also { changed.setEmpty() } }
        val f = frame ?: return
        synchronized(holder) {
            if (window == 0L) return
            // Pixel for pixel, by the CPU. The system enlarges it to the view. Not with the GPU: that of the silidroid VM
            // (Android 16) takes large pictures from some pages too early, which shifts them.
            val began = System.nanoTime()
            val copying = Native.draw(window, f.memory, f.stride, f.width, f.height, part.left, part.top, part.right, part.bottom)
            if (copying >= 0) stats.add(copying, System.nanoTime() - began)
        }
    }

    override fun surfaceCreated(h: SurfaceHolder) = synchronized(holder) { window = Native.open(h.surface) }

    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
        applyFrameRate()
        onSeen(true)
        frame?.let(::show)
    }

    override fun surfaceDestroyed(h: SurfaceHolder) {
        cancelTouches()
        synchronized(holder) {
            if (window != 0L) Native.close(window)
            window = 0L
        }
        onSeen(false)
    }

    /** Every finger that is down is named each time, with what has become of it; Windows takes ten. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (frame == null) return true
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            rightCancelledAt = 0
            cancelTouches()
            val inset = rootWindowInsets?.getInsetsIgnoringVisibility(WindowInsets.Type.systemGestures())?.right ?: 0
            val reach = minOf(width * 0.2f, maxOf(inset.toFloat(), 28f * resources.displayMetrics.density))
            beganOnRight = edgeStart && e.x >= width - reach
        }
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN || e.actionMasked == MotionEvent.ACTION_UP) beganOnRight = false
        if (e.actionMasked == MotionEvent.ACTION_CANCEL) {
            // Some Android builds intercept the stream but omit onBackStarted. Remember which
            // edge was intercepted without treating the cancellation as a committed Back.
            if (beganOnRight) rightCancelledAt = android.os.SystemClock.uptimeMillis()
            cancelTouches()
            return true
        }
        // A swipe near an edge should start at the exact rim (Action Center and the Windows
        // navigation bar). A tap, hold or pinch there still needs its real starting point.
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val band = minOf(24f * resources.displayMetrics.density, height * 0.045f)
            val rim = e.y < band || e.y >= height - band
            val margin = minOf(24f * resources.displayMetrics.density, width * 0.075f)
            if (!rim && edgeStart && (e.x < margin || e.x >= width - margin)) side = e.x >= width / 2f
            if (rim || side != null) {
                pending = MotionEvent.obtain(e)
                postDelayed(press, if (rim) 120 else 240)
                return true
            }
        }
        pending?.let { down ->
            val dx = abs(e.x - down.x)
            val inward = if (down.y < height / 2f) e.y - down.y else down.y - e.y
            if (e.actionMasked == MotionEvent.ACTION_MOVE && maxOf(dx, abs(inward)) <= slop) return true
            val right = side
            if (right != null) {
                // In immersive mode Android may pass the entire swipe through to the surface.
                val travel = if (right) down.x - e.x else e.x - down.x
                if ((e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_UP) &&
                    travel > abs(inward) && travel > slop) {
                    tracking = true
                    removeCallbacks(press)
                }
                if (tracking) {
                    if (e.actionMasked == MotionEvent.ACTION_MOVE) return true
                    val commit = e.actionMasked == MotionEvent.ACTION_UP && travel > abs(inward) &&
                        travel >= minOf(60f * resources.displayMetrics.density, width * 0.22f)
                    cancelTouches()
                    if (commit) onEdge(right)
                    return true
                }
            }
            val swipe = right == null && inward > maxOf(slop.toFloat(), dx) &&
                (e.actionMasked == MotionEvent.ACTION_MOVE || e.actionMasked == MotionEvent.ACTION_UP)
            sendPending(swipe)
            // Under load Android can batch away every MOVE. The guest needs at least one
            // contact update before lift to see a swipe rather than a tap at the rim.
            if (swipe && e.actionMasked == MotionEvent.ACTION_UP) {
                val move = MotionEvent.obtain(e)
                move.action = MotionEvent.ACTION_MOVE
                sendTouch(move)
                move.recycle()
            }
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN || contacts.isNotEmpty()) sendTouch(e)
        return true
    }

    private fun sendPending(edge: Boolean) {
        val down = pending ?: return
        pending = null
        side = null
        removeCallbacks(press)
        if (edge) down.setLocation(down.x, if (down.y < height / 2f) 0f else height.toFloat())
        sendTouch(down)
        down.recycle()
    }

    fun takeRightEdge(): Boolean {
        val time = rightCancelledAt
        rightCancelledAt = 0L
        return time != 0L && android.os.SystemClock.uptimeMillis() - time in 0..800
    }

    private fun sendTouch(e: MotionEvent) {
        val f = frame ?: return
        val changed = when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 'd'
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 'u'
            MotionEvent.ACTION_MOVE -> 'm'
            else -> return
        }
        val fingers = (0 until e.pointerCount).mapNotNull { i ->
            val state = if (i == e.actionIndex) changed else 'm'
            val id = e.getPointerId(i)
            if (state == 'd' && contacts.size >= 10 || state != 'd' && id !in contacts) return@mapNotNull null
            val x = PhoneLayout.pixel(e.getX(i), width, f.width)
            val y = PhoneLayout.pixel(e.getY(i), height, f.height)
            if (state == 'u') contacts.remove(id) else contacts[id] = x to y
            "$id $state $x $y"
        }
        if (fingers.isNotEmpty()) onTouch(e.eventTime, fingers)
    }

    fun release() {
        cancelTouches()
        thread.quitSafely()
    }
}

/** crates/w10m-screen */
internal object Native {
    init {
        System.loadLibrary("w10mscreen")
    }

    /** 0 if the surface is gone. */
    @JvmStatic external fun open(surface: Surface): Long

    @JvmStatic external fun close(window: Long)

    /** Shows a part of the picture. Gives the microseconds that copying took, or less than 0 if the window is not there. */
    @JvmStatic external fun draw(window: Long, picture: ByteBuffer, stride: Int, width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int): Int
}

/** What drawing costs, in the log every two seconds: `adb shell setprop log.tag.W10M.frames DEBUG`. */
private class Stats {
    private var since = System.nanoTime()
    private var copying = 0L // microseconds
    private var longest = 0
    private var all = 0L
    private var count = 0

    fun add(us: Int, ns: Long) {
        count++
        copying += us
        longest = maxOf(longest, us)
        all += ns
        val now = System.nanoTime()
        if (now - since < 2_000_000_000) return
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "%.1f frames a second; copying %.2f ms each, %.2f at most; with waiting for a buffer %.2f".format(count * 1e9 / (now - since), copying / 1e3 / count, longest / 1e3, all / 1e6 / count))
        }
        since = now
        copying = 0
        longest = 0
        all = 0
        count = 0
    }

    private companion object {
        const val TAG = "W10M.frames"
    }
}
