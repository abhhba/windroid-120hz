package run.w10m.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Insets
import android.graphics.Rect
import android.net.LocalServerSocket
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.DisplayCutout
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** An isolated Android test. No guest drive or OS needed. Send a known frame through the real
 * display socket and verify the coordinates and cancellations that would be sent to Windows. */
class DisplayCheck : Instrumentation() {
    private var hold = 0L
    private var fill = true
    private var full = false
    private var native = false
    private var round = false
    private var devices = false
    private var networkChanges = false
    private var gps = false
    private var noFix = false
    private var profile = "device"
    private val lines = LinkedBlockingQueue<String>()
    private fun next() = lines.poll(3, TimeUnit.SECONDS) ?: error("Missing guest input")

    override fun onCreate(arguments: Bundle?) {
        check(PhoneLayout.supportedRates(emptyList()) == listOf(60))
        check(PhoneLayout.supportedRates(listOf(60f, 89.91f, 144f)) == listOf(60, 90))
        check(PhoneLayout.supportedRates(listOf(119.88f, 120f)) == listOf(60, 120))
        check(PhoneLayout.supportedRates(listOf(120f, 90f, 60f)) == listOf(60, 90, 120))
        hold = arguments?.getString("hold")?.toLongOrNull()?.coerceIn(0L, 180000L) ?: 0L
        fill = arguments?.getString("fill") != "false"
        round = arguments?.getString("round") == "true"
        devices = arguments?.getString("devices") == "true"
        networkChanges = arguments?.getString("networkChanges") == "true"
        gps = arguments?.getString("gps") == "true"
        noFix = arguments?.getString("noFix") == "true"
        native = round || arguments?.getString("native") == "true"
        full = native || arguments?.getString("full") == "true"
        profile = arguments?.getString("profile") ?: "device"
        start()
    }

    override fun onStart() {
        try {
            check(targetContext.packageName.endsWith(".phone.probe"))
            val name = "display.check.${System.nanoTime()}"
            val server = LocalServerSocket(name)
            val mode = when {
                round -> PhoneLayout.Mode.ROUND
                native -> PhoneLayout.Mode.EDGE
                full -> PhoneLayout.Mode.FULL
                fill -> PhoneLayout.Mode.SAFE
                else -> PhoneLayout.Mode.FIT
            }
            val w = mode.panel.w
            val h = mode.panel.h
            lateinit var session: Session
            lateinit var sound: Sound
            runOnMainSync {
                session = Session.get(targetContext)
                session.windows.phoneMode = mode
                session.windows.edgeStart = true
                // Only the test substitutes the guest process. All input and display code is unchanged.
                sound = Sound(targetContext) { false }
                Session::class.java.getDeclaredField("state").apply { isAccessible = true }.set(session, Session.State.Starting)
                Session::class.java.getDeclaredField("panel").apply { isAccessible = true }.set(session, mode.panel)
                Session::class.java.getDeclaredField("link").apply { isAccessible = true }
                    .set(session, Link(name, w, h, session, sound))
            }
            val peer = server.accept()
            val samples = LinkedBlockingQueue<String>()
            val motion = LinkedBlockingQueue<String>()
            val activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Thread {
                runCatching {
                    peer.inputStream.bufferedReader().forEachLine {
                        if (devices && it.startsWith("H ")) samples.offer(it)
                        if (devices && it.startsWith("M ")) motion.offer(it)
                        if (it.startsWith("T ") || it.startsWith("k ")) {
                            lines.offer(it)
                            Log.i("DisplayCheck", it)
                        }
                    }
                }
            }.start()
            val image = File(targetContext.cacheDir, "panel.raw")
            RandomAccessFile(image, "rw").use { file ->
                val memory = file.channel.map(FileChannel.MapMode.READ_WRITE, 0, 4L * w * h)
                    .order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                val row = IntArray(w)
                for (y in 0 until h) {
                    for (x in row.indices) row[x] = when {
                        x < 10 || x >= w - 10 -> 0xfff6b64c.toInt()
                        y < 10 || y >= h - 10 -> 0xff70e0c9.toInt()
                        y < 95 || y > h - 150 -> 0xff184888.toInt()
                        x % 144 < 3 || y % 160 < 3 -> 0xff426484.toInt()
                        else -> 0xff13283e.toInt()
                    }
                    memory.put(row)
                }
                peer.setFileDescriptorsForSend(arrayOf(file.fd))
                peer.outputStream.write("f $w $h ${w * 4} 0\n".toByteArray())
                peer.setFileDescriptorsForSend(null)
            }
            image.delete()
            SystemClock.sleep(1300)
            waitForIdleSync()
            // AVDs with a fixed hardware punch hole ignore changes to the framework cutout
            // overlay. Deliver explicit test insets to the same listener for the other shapes.
            var testInsets: WindowInsets? = null
            if (profile != "device") {
                runOnMainSync {
                    val screen = checkNotNull(find(activity.window.decorView))
                    val root = screen.parent.parent as View
                    val width = root.width
                    val height = root.height
                    val top = when (profile) {
                        "corner" -> Rect(width - 180, 0, width, 128)
                        "tall" -> Rect(width / 2 - 160, 0, width / 2 + 160, 212)
                        "double" -> Rect(width / 2 - 72, 0, width / 2 + 72, 106)
                        "none" -> null
                        else -> error("Unknown shape")
                    }
                    val bottom = if (profile == "double") Rect(width / 2 - 100, height - 122, width / 2 + 100, height) else null
                    val area = Insets.of(0, top?.bottom ?: 0, 0, bottom?.height() ?: 0)
                    val cutout = top?.let { DisplayCutout(area, null, it, null, bottom, Insets.NONE) }
                    val ins = WindowInsets.Builder(root.rootWindowInsets).setDisplayCutout(cutout)
                        .setInsetsIgnoringVisibility(WindowInsets.Type.displayCutout(), area)
                        .setInsets(WindowInsets.Type.displayCutout(), area).build()
                    testInsets = ins
                    root.dispatchApplyWindowInsets(ins)
                }
                waitForIdleSync()
            }
            lateinit var info: String
            var hasTop = false
            runOnMainSync {
                check(session.state == Session.State.Running)
                val screen = find(activity.window.decorView) ?: error("No screen")
                val root = screen.parent as View
                val ins = testInsets ?: root.rootWindowInsets
                val cut = ins.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
                val radius = maxOf(ins.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0,
                    ins.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0,
                    (mode.panel.top * root.width + w - 1) / w)
                val safe = when {
                    round -> Insets.of(cut.left, maxOf(cut.top, radius), cut.right, cut.bottom)
                    full -> Insets.NONE
                    else -> cut
                }
                val bottom = if (full) safe.bottom else maxOf(safe.bottom, root.rootWindowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.mandatorySystemGestures()).bottom)
                hasTop = screen.top > 2
                val content = root.parent as ViewGroup
                val menu = content.getChildAt(content.childCount - 1)
                val box = Rect()
                menu.getHitRect(box)
                info = "${root.width}x${root.height} profile=$profile safe=$safe bottom=$bottom view=${screen.left},${screen.top}..${screen.right},${screen.bottom} fill=$fill full=$full native=$native menu=$box"
                Log.i("DisplayCheck", info)
                check(ins.displayCutout?.boundingRects.orEmpty().none { Rect.intersects(it, box) }) { info }
                if (round) {
                    check(box.left >= radius && box.right <= root.width - radius && box.top >= 0 && box.bottom <= screen.top) { info }
                    if (root.width == 1272 && root.height == 2772 && safe.top == 176 && bottom == 0) {
                        check(screen.top == 176 && screen.bottom == 2772 && screen.width == 1272) { info }
                    }
                }
                check(screen.left >= safe.left && screen.top >= safe.top && screen.right <= root.width - safe.right && screen.bottom <= root.height - bottom) { info }
                val available = root.width - safe.left - safe.right to root.height - safe.top - bottom
                check(screen.holder.surfaceFrame == Rect(0, 0, w, h)) { "Unexpected buffer: ${screen.holder.surfaceFrame}" }
                if (native) {
                    check(kotlin.math.abs(screen.width * h - screen.height * w) <= maxOf(w, h) / 2) { info }
                    check(screen.width == available.first || screen.height == available.second) { info }
                } else if (fill && available.second.toDouble() / available.first in 1.78..2.5) {
                    check(screen.width == available.first && screen.height == available.second) { info }
                } else check(kotlin.math.abs(screen.width * 16 - screen.height * 9) <= 9) { info }
                val start = SystemClock.uptimeMillis()
                fun touch(action: Int, x: Float, y: Float) {
                    val e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
                    screen.dispatchTouchEvent(e)
                    e.recycle()
                }
                touch(MotionEvent.ACTION_DOWN, screen.width / 2f, screen.height / 2f)
                touch(MotionEvent.ACTION_MOVE, -1f, screen.height + 1f)
                touch(MotionEvent.ACTION_UP, screen.width + 1f, -1f)
                touch(MotionEvent.ACTION_DOWN, screen.width / 2f, screen.height / 2f)
                screen.cancelTouches()
                screen.cancelTouches()
                touch(MotionEvent.ACTION_UP, 0f, 0f)
                val mid = screen.height / 2f
                val half = screen.width / 2f
                fun drag(x1: Float, y1: Float, x2: Float, y2: Float, cancel: Boolean = false) {
                    touch(MotionEvent.ACTION_DOWN, x1, y1)
                    touch(MotionEvent.ACTION_MOVE, x2, y2)
                    touch(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, x2, y2)
                }
                drag(half, 9f, half, mid)
                drag(half, screen.height - 9f, half, mid)
                drag(2f, mid, half, mid)
                drag(screen.width - 2f, mid, half, mid)
                drag(screen.width - 2f, mid, half, mid, true)
                touch(MotionEvent.ACTION_DOWN, half, 10f)
                touch(MotionEvent.ACTION_UP, half, 10f)
                touch(MotionEvent.ACTION_DOWN, half, 9f)
                touch(MotionEvent.ACTION_UP, half, mid)
                if (screen.top > 2) {
                    fun above(action: Int, y: Float) {
                        val e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, half + screen.left, y, 0)
                        root.dispatchTouchEvent(e)
                        e.recycle()
                    }
                    above(MotionEvent.ACTION_DOWN, 1f)
                    above(MotionEvent.ACTION_UP, 1f) // no guest action
                    above(MotionEvent.ACTION_DOWN, 1f)
                    above(MotionEvent.ACTION_MOVE, mid + screen.top)
                    above(MotionEvent.ACTION_UP, mid + screen.top)
                }
            }
            val x = w / 2
            val y = h / 2
            val fromTop = listOf("d $x 0", "m $x $y", "u $x $y")
            for (expected in listOf("d $x $y", "m 0 ${h - 1}", "u ${w - 1} 0", "d $x $y", "c $x $y") +
                fromTop + listOf("d $x ${h - 1}", "m $x $y", "u $x $y")) {
                val actual = next()
                check(actual.endsWith(" 1 0 $expected")) { "$expected / $actual" }
            }
            for (key in listOf("k 166 1", "k 166 0", "k 91 1", "k 91 0")) check(next() == key) { key }
            val tap = next().substringAfter(" 1 0 d $x ").toInt()
            check(tap > 0 && next().endsWith(" 1 0 u $x $tap"))
            for (expected in fromTop) check(next().endsWith(" 1 0 $expected"))
            if (hasTop) {
                for (expected in fromTop) check(next().endsWith(" 1 0 $expected"))
            }
            check(lines.poll(200, TimeUnit.MILLISECONDS) == null)
            if (devices) {
                verifyDevices(session, peer, samples, gps, noFix)
                check(motion.poll(2, TimeUnit.SECONDS) == "M off")
                // The common background case and the simulated permission dialog
                // both cause the driver to discard its foreground samples.
                repeat(if (gps || noFix) 1 else 2) { check(motion.poll(2, TimeUnit.SECONDS) == "M clear") }
                verifySensorDemand(session, peer, motion)
                verifyReconnect(server, peer, session)
                info += " devices=pass gps=" + when { noFix -> "timeout"; gps -> "mock"; else -> "disabled" }
            }
            if (networkChanges) {
                verifyNetworkChanges()
                info += " network=cell-offline-cell"
            }
            Log.i("DisplayCheck", "PASS $info")
            SystemClock.sleep(hold)
            runOnMainSync { session.link?.close(); sound.stop(); activity.finish() }
            peer.close()
            server.close()
            finish(Activity.RESULT_OK, Bundle().apply { putString("result", "PASS $info") })
        } catch (e: Throwable) {
            Log.e("DisplayCheck", "FAIL", e)
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("result", e.stackTraceToString()) })
        }
    }

    private fun find(v: View): Screen? {
        if (v is Screen) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }
}
