package run.w10m.app

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.RoundedCorner
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import android.window.BackEvent
import android.window.OnBackAnimationCallback

/** The screen of Windows; before it is there, how far it is; and the Menu button over both. */
class MainActivity : Activity() {
    private lateinit var session: Session
    private lateinit var updater: AppUpdater
    private lateinit var screen: Screen
    private lateinit var viewport: PhoneViewport
    private lateinit var root: FrameLayout
    private lateinit var panel: Panel

    /** Cover the previous session only until the new guest has its first frame. */
    private lateinit var black: View
    private lateinit var guide: Guide
    private lateinit var menu: ImageView
    private lateinit var look: Look

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = Session.get(this)
        updater = AppUpdater.get(this)
        updater.onAppStart()

        screen = Screen(this).apply { panel = session.panel; fillPhone = stretch() }
        viewport = PhoneViewport(screen)
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(viewport, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            setOnApplyWindowInsetsListener { _, insets ->
                bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
                // Keep the viewport stable through transient bar changes. Only the explicit
                // edge-to-edge mode draws behind the cutout and Android navigation area.
                val cut = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
                holes = insets.displayCutout?.boundingRects.orEmpty()
                val gestures = insets.getInsetsIgnoringVisibility(WindowInsets.Type.mandatorySystemGestures())
                val left = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
                val right = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
                val active = session.panel
                val measured = if (active.top == 0) 0 else (active.top * root.width + active.w - 1) / active.w
                cornerRadius = maxOf(left, right, measured)
                when {
                    active == PhoneLayout.Panel.ROUND ->
                        viewport.setPadding(cut.left, maxOf(cornerRadius, cut.top), cut.right, cut.bottom)
                    edgeToEdge() -> viewport.setPadding(0, 0, 0, 0)
                    else -> viewport.setPadding(cut.left, cut.top, cut.right, maxOf(cut.bottom, gestures.bottom))
                }
                placeMenu()
                restoreBars(insets)
                insets
            }
        }
        // Insets may be delivered before the root has its first width. A measured
        // corner fallback then needs one more pass, including after multi-window resize.
        root.addOnLayoutChangeListener { view, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL && session.panel.top > 0) view.post { view.requestApplyInsets() }
        }
        screen.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeMenu() }
        setContentView(root)
        pages()
        window.insetsController?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        screen.onSeen = { yes ->
            session.seen(yes)
            session.hub.foreground(yes && resumed && hasWindowFocus())
        }
        screen.onTouch = { ms, fingers -> session.link?.touch(ms, fingers) }
        screen.onEdge = { right ->
            // Only our own committed edge gesture needs feedback. Android supplies
            // its own when it handles Back, including predictive back gestures.
            if (session.windows.edgeFeedback && session.state == Session.State.Running)
                screen.performHapticFeedback(android.view.HapticFeedbackConstants.GESTURE_END)
            navigationKey(right)
        }
        session.onNewFrame = screen::show
        session.frame?.let { screen.show(it) }
        session.onState = ::show
        session.onNewColors = { show(session.state) }
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        session.onSoundHint = { h ->
            val text = when (h) {
                Sound.Hint.ANDROID_IS_SILENT -> R.string.sound_android_is_silent
                Sound.Hint.ANOTHER_APP_PLAYS -> R.string.sound_another_app_plays
                Sound.Hint.NO_STREAM -> R.string.sound_no_stream
            }
            runOnUiThread { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
        }
        session.camera.onAsk = ::askForCamera
        session.wifi.onAsk = ::askForNames
        session.hub.askPermission = ::askForLocation
        session.hub.showNetwork = ::openNetwork
        show(session.state)

        // For apps that target 36 Android 16 calls nothing else.
        if (Build.VERSION.SDK_INT >= 34) registerEdges()
        else if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::back)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    /** The app's own pages, in Windows' colours. */
    private fun pages() {
        look = Look(this)
        root.removeViews(1, root.childCount - 1)
        panel = Panel(this, look, session, ::pick) { settings(SettingsActivity.LOGS) }
        black = View(this).apply { setBackgroundColor(Color.BLACK) }
        guide = Guide(this, look, session.windows.limit, start = { session.start() }, despite = { session.startDespite() })
        menu = look.iconButton(R.drawable.ic_settings, R.string.menu) { settings(null) }
        for (p in listOf(panel, black)) root.addView(p.apply { visibility = View.GONE }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(guide, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(menu, FrameLayout.LayoutParams(look.epx(48), look.epx(48), Gravity.TOP or Gravity.LEFT))
        root.requestApplyInsets()
        Look.bars(this)
    }

    private fun settings(page: String?) =
        startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.FROM_WINDOWS, true).putExtra(SettingsActivity.PAGE, page))

    /** Android's bar at the top, or what the camera takes of the screen there. */
    private var bars = 0
    private var holes = emptyList<Rect>()
    private var cornerRadius = 0
    private fun edgeToEdge() = session.panel == PhoneLayout.Panel.EDGE ||
        session.panel == PhoneLayout.Panel.STOCK && session.windows.phoneMode == PhoneLayout.Mode.FULL
    private fun stretch() = session.windows.phoneMode.let { it == PhoneLayout.Mode.FULL || it == PhoneLayout.Mode.SAFE }

    /** Beside Windows, where the phone's screen is longer than that of Windows; over it, and hardly to be seen, where it is not. */
    private fun placeMenu() {
        val windows = session.state == Session.State.Running
        val on = look
        val full = windows && edgeToEdge()
        val size = look.epx(if (full) 36 else 48)
        val free = screen.top
        // Place the whole hit target beyond the arc when the menu is above the screen.
        val inset = if (windows && free > 0 && !full) cornerRadius.coerceAtMost(root.width / 3) else 0
        val right = (root.width - maxOf(viewport.paddingRight, inset) - size).coerceAtLeast(viewport.paddingLeft)
        // A centre punch hole leaves both corners free. Prefer the empty strip next to it to
        // covering the Windows clock. On a corner-notch phone try the opposite side as well.
        val h = minOf(size, free)
        val y = (free - h) / 2
        val corner = if (windows && h >= look.epx(28)) listOf(right, maxOf(viewport.paddingLeft, inset)).firstOrNull { x ->
            holes.none { Rect.intersects(it, Rect(x, y, x + size, y + h)) }
        } else null
        val beside = corner != null || windows && free - viewport.paddingTop >= size
        // The Windows clock and battery occupy the far right. The space nearest a central
        // camera is normally clear. Test the entire hit target, including both sides of the hole.
        val camera = holes.firstOrNull { it.top <= 0 && it.bottom > 0 }
        val menuTop = if (full && camera != null) ((camera.bottom - size) / 2).coerceAtLeast(0) else 0
        val anchor = if (full) listOfNotNull(
            camera?.right?.plus(look.epx(4)), camera?.left?.minus(size + look.epx(4)),
            (root.width - size) / 2, right, 0
        ).firstOrNull { x ->
            x >= 0 && x + size <= root.width &&
                holes.none { Rect.intersects(it, Rect(x, menuTop, x + size, menuTop + size)) }
        } else null
        val height = if (corner != null) h else size
        if (menu.layoutParams.height != height || menu.layoutParams.width != size) {
            menu.layoutParams = menu.layoutParams.apply { this.height = height; width = size }
            val pad = ((height - look.epx(if (full) 16 else 20)) / 2).coerceAtLeast(0)
            menu.setPadding(0, pad, 0, pad)
        }
        menu.translationY = when {
            !windows -> bars
            corner != null -> y
            beside -> (viewport.paddingTop + free - size) / 2
            anchor != null -> menuTop
            full -> camera?.bottom ?: 0
            else -> viewport.paddingTop
        }.toFloat()
        menu.translationX = (corner ?: anchor ?: right).toFloat()
        // It is white on black there, whatever Windows' colours are: what is beside Windows' screen is black.
        menu.imageTintList = ColorStateList.valueOf(if (!windows) on.fore else if (beside) 0xBFFFFFFF.toInt() else Color.WHITE)
        menu.background = look.pressed(ColorDrawable(if (windows && !beside && !full) 0x66000000 else 0), if (windows) 0x33FFFFFF else on.part(0.2f))
        menu.alpha = if (windows && !beside) 0.5f else 1f
    }

    private var resumed = false

    private val displays = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            if (id == display?.displayId) rememberRate()
        }
    }

    private fun rememberRate() {
        if (resumed && hasWindowFocus() && screen.requestedHz != 0) {
            val hz = display?.refreshRate ?: return
            session.lastDisplayHz = kotlin.math.round(hz).toInt()
            session.hub.displayHz = session.lastDisplayHz
        }
    }

    private fun requestRate() {
        if (!session.windows.onePlusPanel) return
        val hz = if (resumed && hasWindowFocus() && session.state == Session.State.Running && !isInMultiWindowMode)
            session.refreshHz else 0
        val current = display?.mode
        val mode = if (hz == 0 || current == null) 0 else display?.supportedModes?.firstOrNull {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight &&
                kotlin.math.abs(it.refreshRate - hz) < 0.5f
        }?.modeId ?: 0
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId != mode || attrs.preferredRefreshRate != hz.toFloat()) {
            attrs.preferredDisplayModeId = mode
            attrs.preferredRefreshRate = hz.toFloat()
            window.attributes = attrs
        }
        screen.requestedHz = hz
        rememberRate()
    }

    override fun onMultiWindowModeChanged(multi: Boolean, config: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(multi, config)
        if (::screen.isInitialized) requestRate()
    }

    private val rehide = Runnable {
        val insets = root.rootWindowInsets ?: return@Runnable
        if (resumed && hasWindowFocus() && !isInMultiWindowMode && session.state == Session.State.Running &&
            !insets.isVisible(WindowInsets.Type.ime())) window.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    private fun restoreBars(insets: WindowInsets) {
        root.removeCallbacks(rehide)
        if (resumed && session.state == Session.State.Running && !insets.isVisible(WindowInsets.Type.ime()) &&
            (insets.isVisible(WindowInsets.Type.statusBars()) || insets.isVisible(WindowInsets.Type.navigationBars()))) {
            root.postDelayed(rehide, 2000)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!::screen.isInitialized) return
        session.hub.foreground(hasFocus && resumed)
        requestRate()
        if (hasFocus) {
            pinIfRequested()
        }
        if (hasFocus) root.rootWindowInsets?.let(::restoreBars) else screen.cancelTouches()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        session.hub.foreground(false)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displays)
        requestRate()
        root.removeCallbacks(rehide)
        screen.cancelTouches()
        updater.onActivityPaused(this)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        session.hub.foreground(hasWindowFocus())
        getSystemService(DisplayManager::class.java).registerDisplayListener(displays, null)
        requestRate()
        pinIfRequested()
        screen.fillPhone = stretch()
        screen.edgeStart = session.state == Session.State.Running && session.windows.edgeStart
        root.requestApplyInsets()
        guide.look()
        askForCamera()
        askForNames()
        updater.onActivityResumed(this)
    }

    /** Only the in-app settings button can set the request. Never pin on a normal launch. */
    private fun pinIfRequested() {
        if (!session.pinRequested || !resumed || !hasWindowFocus()) return
        session.pinRequested = false
        if (session.state != Session.State.Running) return
        val manager = getSystemService(ActivityManager::class.java)
        if (manager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE ||
            getSystemService(android.app.admin.DevicePolicyManager::class.java).isLockTaskPermitted(packageName)) return
        try {
            startLockTask()
        } catch (_: RuntimeException) {
            Toast.makeText(this, R.string.phone_pin_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    /** Keep permission dialogs for camera, location and network names mutually exclusive. */
    private var asks = false

    /** A Windows program wants the camera for the first time. If nobody sees the app then, the question comes when it is seen again. */
    private var askedAt = 0L
    private var blocked: Dialog? = null

    private fun askForCamera() {
        if (!session.camera.asking || asks || !resumed) return
        asks = true
        askedAt = SystemClock.uptimeMillis()
        requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA)
    }

    private fun askForLocation(): Boolean {
        if (asks || !resumed || !hasWindowFocus() || isFinishing) return false
        asks = true
        requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), LOCATION)
        return true
    }

    private fun openNetwork() {
        if (resumed && hasWindowFocus() && !isFinishing) PhoneActions.internet(this)
    }

    /** The user looks at the Wi-Fi networks in Windows. Android asks for the location then, so it is said first what for. */
    private fun askForNames() {
        if (!session.wifi.asking || asks || !resumed) return
        asks = true
        Ask(this, getString(R.string.wifi_title), getString(R.string.wifi_why), R.string.wifi_go_on, R.string.wifi_no, refused = { named(false) }) {
            askedAt = SystemClock.uptimeMillis()
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), NAMES)
        }.show()
    }

    private fun named(yes: Boolean) {
        asks = false
        session.wifi.answered(yes)
        askForCamera()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        when (code) {
            LOCATION -> {
                asks = false
                session.hub.permissionResult(results.any { it == PackageManager.PERMISSION_GRANTED })
            }
            CAMERA -> {
                asks = false
                // Without a result Android has not shown the question, as another one was there.
                if (results.isEmpty()) return
                val yes = results[0] == PackageManager.PERMISSION_GRANTED
                session.camera.answered(yes)
                if (!yes && unasked(Manifest.permission.CAMERA)) onlySettingsHelp(R.string.camera_blocked, R.string.camera_blocked_how)
                askForNames()
            }
            // The user may allow the rough location only; that gives no names.
            NAMES -> {
                if (results.isEmpty()) {
                    asks = false
                    return
                }
                val yes = results.getOrNull(permissions.indexOf(Manifest.permission.ACCESS_FINE_LOCATION)) == PackageManager.PERMISSION_GRANTED
                named(yes)
                if (!yes && unasked(Manifest.permission.ACCESS_FINE_LOCATION)) onlySettingsHelp(R.string.wifi_blocked, R.string.wifi_blocked_how)
            }
            else -> {
                askForCamera()
                askForNames()
            }
        }
    }

    /** After two refusals Android answers "no" by itself, at once and without a question. Then only its settings help. */
    private fun unasked(permission: String) = SystemClock.uptimeMillis() - askedAt < 400 && !shouldShowRequestPermissionRationale(permission)

    private fun onlySettingsHelp(title: Int, how: Int) {
        if (isFinishing || blocked?.isShowing == true) return
        blocked = Ask(this, getString(title), getString(how), R.string.camera_blocked_open) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }.apply { show() }
    }

    /** Android has no type for a pack, so every file can be chosen. */
    private fun pick() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PACK)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "$e", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val pack = (if (code == PACK) data?.data else null) ?: return
        session.check(pack, wrong = { why ->
            if (!isFinishing && !isDestroyed) Ask(this, getString(R.string.pick), why, no = null).show()
        }) { session.take(pack) }
    }

    override fun onDestroy() {
        super.onDestroy()
        updater.onActivityDestroyed(this)
        session.onState = {}
        session.onNewColors = {}
        session.onSoundHint = {}
        session.camera.onAsk = {}
        session.wifi.onAsk = {}
        session.hub.askPermission = { false }
        session.hub.showNetwork = {}
        session.onNewFrame = { _, _ -> }
        screen.release()
    }

    private fun show(s: Session.State) {
        val windows = s == Session.State.Running
        val starting = s == Session.State.Starting
        val closing = s == Session.State.Closing
        val fullscreen = windows || closing || starting
        if (screen.panel != session.panel) {
            screen.panel = session.panel
            screen.fillPhone = stretch()
            root.requestApplyInsets()
        }
        viewport.running = windows
        screen.edgeStart = windows && session.windows.edgeStart
        if (!windows) screen.cancelTouches()
        if (look.old()) pages()
        guide.show(s == Session.State.Limited)
        // On shutdown the desktop keeps presenting frames until the kernel exits.
        // Leave those frames (including Windows' own farewell) visible, without Android progress UI.
        panel.visibility = if (fullscreen) View.GONE else View.VISIBLE
        if (!fullscreen) panel.show(s)
        black.visibility = if (starting) View.VISIBLE else View.GONE
        menu.visibility = if (closing || starting || windows && session.startingDesktop) View.GONE else View.VISIBLE
        requestRate()
        Look.dress(this, light = look.colors.light && !fullscreen)
        // Windows has the whole screen; the time and the battery stay to be seen for who waits for a download.
        window.insetsController?.apply { if (fullscreen) hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars()) }
        placeMenu()
        if (s is Session.State.Unpacking || starting || closing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Keys of a keyboard. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // The navigation service may dispatch a virtual BACK to finish a side swipe without
        // animation. Only a physical keyboard key should discard the recorded edge here.
        if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_DOWN && e.deviceId >= 0) screen.takeRightEdge()
        val volume = when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 0xAF
            KeyEvent.KEYCODE_VOLUME_DOWN -> 0xAE
            KeyEvent.KEYCODE_VOLUME_MUTE -> 0xAD
            else -> 0
        }
        if (volume != 0) {
            val windows = session.state == Session.State.Running
            return windows && session.volume(volume, e.action == KeyEvent.ACTION_DOWN) || super.dispatchKeyEvent(e)
        }
        val code = when (e.keyCode) {
            KeyEvent.KEYCODE_ENTER -> 0x0D
            KeyEvent.KEYCODE_DEL -> 0x08
            KeyEvent.KEYCODE_TAB -> 0x09
            KeyEvent.KEYCODE_SPACE -> 0x20
            KeyEvent.KEYCODE_ESCAPE -> 0x1B
            KeyEvent.KEYCODE_META_LEFT -> 0x5B
            KeyEvent.KEYCODE_DPAD_LEFT -> 0x25
            KeyEvent.KEYCODE_DPAD_UP -> 0x26
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0x27
            KeyEvent.KEYCODE_DPAD_DOWN -> 0x28
            KeyEvent.KEYCODE_NUMPAD_ENTER -> 0x0D
            KeyEvent.KEYCODE_FORWARD_DEL -> 0x2E
            KeyEvent.KEYCODE_MOVE_HOME -> 0x24
            KeyEvent.KEYCODE_MOVE_END -> 0x23
            KeyEvent.KEYCODE_PAGE_UP -> 0x21
            KeyEvent.KEYCODE_PAGE_DOWN -> 0x22
            KeyEvent.KEYCODE_CAPS_LOCK -> 0x14
            KeyEvent.KEYCODE_SHIFT_LEFT -> 0xA0
            KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xA1
            KeyEvent.KEYCODE_CTRL_LEFT -> 0xA2
            KeyEvent.KEYCODE_CTRL_RIGHT -> 0xA3
            KeyEvent.KEYCODE_ALT_LEFT -> 0xA4
            KeyEvent.KEYCODE_ALT_RIGHT -> 0xA5
            KeyEvent.KEYCODE_SEMICOLON -> 0xBA
            KeyEvent.KEYCODE_EQUALS -> 0xBB
            KeyEvent.KEYCODE_COMMA -> 0xBC
            KeyEvent.KEYCODE_MINUS -> 0xBD
            KeyEvent.KEYCODE_PERIOD -> 0xBE
            KeyEvent.KEYCODE_SLASH -> 0xBF
            KeyEvent.KEYCODE_GRAVE -> 0xC0
            KeyEvent.KEYCODE_LEFT_BRACKET -> 0xDB
            KeyEvent.KEYCODE_BACKSLASH -> 0xDC
            KeyEvent.KEYCODE_RIGHT_BRACKET -> 0xDD
            KeyEvent.KEYCODE_APOSTROPHE -> 0xDE
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 0x30 + e.keyCode - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 0x41 + e.keyCode - KeyEvent.KEYCODE_A
            else -> return super.dispatchKeyEvent(e)
        }
        val link = session.link
        if (link == null || session.state != Session.State.Running) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN || e.action == KeyEvent.ACTION_UP) link.key(code, e.action == KeyEvent.ACTION_DOWN)
        return true
    }

    /** Android's Back is Windows' Back button too. */
    private fun back() = navigationKey(screen.takeRightEdge())

    private fun navigationKey(right: Boolean) {
        val link = session.link
        if (link != null && session.state == Session.State.Running) {
            val code = if (right && session.windows.edgeStart) 0x5B else 0xA6 // VK_LWIN / VK_BROWSER_BACK
            link.key(code, true)
            link.key(code, false)
        } else {
            moveTaskToBack(true)
        }
    }

    /** Android 14+ tells us which edge was used. A cancelled swipe must not send any Windows key. */
    @android.annotation.TargetApi(34)
    private fun registerEdges() {
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, object : OnBackAnimationCallback {
            private var right: Boolean? = null
            override fun onBackStarted(event: BackEvent) {
                right = event.swipeEdge == BackEvent.EDGE_RIGHT
            }
            override fun onBackCancelled() {
                right = null
                screen.takeRightEdge()
            }
            override fun onBackInvoked() {
                val intercepted = screen.takeRightEdge()
                navigationKey(right ?: intercepted)
                right = null
            }
        })
    }

    @Deprecated("Only called before Android 13")
    override fun onBackPressed() = back()

    private companion object {
        /** The number of the question for the camera; 1 is the one for notifications. */
        const val CAMERA = 2

        /** The one for the names of Wi-Fi networks. */
        const val NAMES = 3
        const val LOCATION = 4

        /** The one for a file. */
        const val PACK = 4
    }
}
