package run.w10m.app

import android.app.Instrumentation
import android.location.Location
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.NetworkCapabilities
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Optional test of actual ConnectivityManager callbacks on the disposable SDK AVD.
 * The runner checks the emulator name first. Never change connectivity on a real phone. */
internal fun Instrumentation.verifyNetworkChanges() {
    check(targetContext.packageName.endsWith(".phone.probe") && Build.FINGERPRINT.contains("sdk_gphone"))
    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
    check(shell("getprop ro.kernel.qemu") == "1" && shell("getprop ro.boot.qemu.avd_name") == "WinDroidUi35")
    val wifi = shell("settings get global wifi_on")
    check(wifi in listOf("0", "1") && shell("settings get global mobile_data") == "1")
    val lines = LinkedBlockingQueue<String>()
    val flags = LinkedBlockingQueue<Int>()
    val test = Device(targetContext, Handler(Looper.getMainLooper()), { if (it.startsWith("N ")) lines.add(it) }, flags::add)
    fun await(kind: String, transport: Int) {
        val end = SystemClock.elapsedRealtime() + 12000
        var route = false
        var state = false
        while (SystemClock.elapsedRealtime() < end) {
            val line = lines.poll(100, TimeUnit.MILLISECONDS)
            if (line != null && line.startsWith("N $kind ")) route = true
            val f = flags.poll()
            if (f != null && f and 7 == transport) state = true
            if (state && route) return
        }
        error("Default network did not reach $kind (route=$route state=$state)")
    }
    runOnMainSync { test.start() }
    try {
        shell("svc wifi disable")
        await("cell", 2)
        lines.clear()
        flags.clear()
        shell("svc data disable")
        await("none", 0)
        lines.clear()
        flags.clear()
        shell("svc data enable")
        await("cell", 2)
    } finally {
        shell("svc data enable")
        if (wifi == "1") shell("svc wifi enable")
        runOnMainSync { test.stop() }
    }
}

internal fun Instrumentation.verifySensorDemand(session: Session, peer: LocalSocket, samples: LinkedBlockingQueue<String>) {
    val sensors = session.hub.systemSensors
    fun send(interval: Int) = peer.outputStream.write("H sensors $interval 0 0 0 0 0 0 0 0\n".toByteArray())
    fun reading() {
        val line = checkNotNull(samples.poll(2500, TimeUnit.MILLISECONDS))
        check(line.matches(Regex("M 0( -?[0-9]+){6}")))
        val parts = line.split(" ")
        for (i in 4..7) check(Float.fromBits(parts[i].toInt()).isFinite())
    }
    fun until(message: String) {
        val end = SystemClock.elapsedRealtime() + 2000
        while (SystemClock.elapsedRealtime() < end) if (samples.poll(150, TimeUnit.MILLISECONDS) == message) return
        error("Missing sensor stop message")
    }
    runOnMainSync {
        session.hub.foreground(true)
        sensors.begin(checkNotNull(session.link)::tell)
    }
    check(checkNotNull(samples.poll(2000, TimeUnit.MILLISECONDS)).matches(Regex("M have( -?[0-9]+){27}")))
    send(40)
    reading()
    reading()
    // A malformed or partially valid demand cannot replace the working request.
    peer.outputStream.write("H sensors 0 0 0 0 -1 0 0 0 0\n".toByteArray())
    reading()
    runOnMainSync { session.hub.foreground(false) }
    until("M clear")
    check(samples.poll(280, TimeUnit.MILLISECONDS) == null)
    runOnMainSync { session.hub.foreground(true) }
    reading()
    send(0)
    SystemClock.sleep(150)
    samples.clear()
    check(samples.poll(280, TimeUnit.MILLISECONDS) == null)
    runOnMainSync { sensors.end() }
    until("M off")
    send(20)
    check(samples.poll(280, TimeUnit.MILLISECONDS) == null)
}

/** A replacement connection must get the current switch, never old hardware readings. */
internal fun Instrumentation.verifyReconnect(server: LocalServerSocket, old: LocalSocket, session: Session) {
    fun accept(from: LocalSocket): LocalSocket {
        val pending = FutureTask { server.accept() }
        Thread(pending, "probe-connect").start()
        from.shutdownOutput()
        return pending.get(4, TimeUnit.SECONDS).apply { soTimeout = 3000 }
    }
    val sensors = session.hub.systemSensors
    accept(old).use { next ->
        val lines = next.inputStream.bufferedReader()
        check(lines.readLine().startsWith("z "))
        check(lines.readLine() == "M clear")
        check(lines.readLine() == "H clear")
        check(lines.readLine() == "M off")
        runOnMainSync { sensors.begin(checkNotNull(session.link)::tell) }
        check(lines.readLine().startsWith("M have "))
        next.outputStream.write("H sensors 40 0 0 0 0 0 0 0 0\n".toByteArray())
        check(lines.readLine().startsWith("M 0 "))
        accept(next).use { resumed ->
            val current = resumed.inputStream.bufferedReader()
            check(current.readLine().startsWith("z "))
            check(current.readLine() == "M clear")
            check(current.readLine() == "H clear")
            check(current.readLine().startsWith("M have "))
            SystemClock.sleep(300)
            check(!current.ready())
            resumed.outputStream.write("H sensors 40 0 0 0 0 0 0 0 0\n".toByteArray())
            check(current.readLine().startsWith("M 0 "))
            runOnMainSync { sensors.end() }
        }
    }
}

/** Round trip from a test Windows client to the Android sensors and back. Only on our AVD. */
internal fun Instrumentation.verifyDevices(session: Session, peer: LocalSocket, samples: LinkedBlockingQueue<String>,
                                            gps: Boolean, noFix: Boolean) {
    check(targetContext.packageName.endsWith(".phone.probe") && Build.FINGERPRINT.contains("sdk_gphone"))
    fun send(s: String) = peer.outputStream.write("s H $s\n".toByteArray())
    fun await(timeout: Long = 2500, accept: (IntArray) -> Boolean): IntArray {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) {
            val line = samples.poll(200, TimeUnit.MILLISECONDS) ?: continue
            if (line == "H clear") continue
            check(line.matches(Regex("H( -?[0-9]+){32}")))
            val fields = line.drop(2).split(" ").map { it.toInt() }.toIntArray()
            check(fields[0] == 1 && fields[3] == 0)
            if (accept(fields)) return fields
        }
        error("Timed out waiting for a device update")
    }
    fun cleared() {
        val end = SystemClock.elapsedRealtime() + 3600
        while (SystemClock.elapsedRealtime() < end) if (samples.poll(100, TimeUnit.MILLISECONDS) == "H clear") return
        error("Missing lease expiration")
    }
    val wifi = setOf(NetworkCapabilities.TRANSPORT_WIFI)
    val vpn = wifi + NetworkCapabilities.TRANSPORT_VPN
    val cell = setOf(NetworkCapabilities.TRANSPORT_CELLULAR)
    val validated = setOf(NetworkCapabilities.NET_CAPABILITY_VALIDATED, NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    val signIn = validated + NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL
    val flags = listOf(Device.networkFlags(null, false, false, false),
        Device.classify(wifi::contains, validated::contains, false, false, false),
        Device.classify(vpn::contains, validated::contains, false, true, false),
        Device.classify(wifi::contains, validated::contains, true, false, true),
        Device.classify(cell::contains, { false }, false, false, true),
        Device.classify(wifi::contains, signIn::contains, false, false, true))
    check(flags == listOf(0, 17, 281, 65, 50, 129)) { "Network flag mismatch $flags" }
    runOnMainSync { session.hub.foreground(true) }
    send("motion")
    check(await { it[4] == -1 }.sliceArray(5..26).all { it == 0 })
    runOnMainSync { session.hub.systemSensors.begin {} }
    send("watch")
    check(await { it[4] > 0 }[5] == 0)
    for (state in flags.drop(1)) {
        runOnMainSync { session.hub.network = state }
        await { it[1] == state }
    }
    send("motion")
    await { it[5] and 1 == 1 && it[31] in 0..1000 }
    runOnMainSync { session.hub.blockSensors() }
    check(await { it[4] == -1 }.sliceArray(5..26).all { it == 0 })
    send("motion")
    check(await { it[4] == -1 }.sliceArray(5..26).all { it == 0 })
    runOnMainSync { session.hub.systemSensors.begin {} }
    send("motion")
    await { it[5] and 1 == 1 && it[31] in 0..1000 }
    send("watch")
    val stopped = await { it[5] == 0 }
    check(stopped.sliceArray(6..26).all { it == 0 })
    send("stop")
    cleared()
    send("motion")
    await { it[5] != 0 }
    runOnMainSync { session.hub.foreground(false) }
    cleared()
    send("motion")
    send("locate")
    check(samples.poll(400, TimeUnit.MILLISECONDS) == null)
    runOnMainSync { session.hub.foreground(true) }
    send("motion")
    await { it[5] != 0 }
    cleared()
    check(samples.poll(300, TimeUnit.MILLISECONDS) == null)
    if (noFix) {
        val started = SystemClock.elapsedRealtime()
        send("locate")
        do {
            send("watch")
            val result = await { it[27] != 0 }
            if (result[27] == 6) {
                check(SystemClock.elapsedRealtime() - started in 19000..22500)
                check(result.sliceArray(28..30).all { it == 0 } && result[5] and 512 == 0)
                break
            }
            check(result[27] == 1 && SystemClock.elapsedRealtime() - started < 22500)
            SystemClock.sleep(400)
        } while (true)
        send("stop")
        cleared()
    } else if (gps) {
        // Same public SDK fixture as test_phone.py. Known east-positive
        // declination and headings on either side of the north crossing.
        val example = Location("fixture").apply { latitude = 37.422; longitude = -122.084 }
        check(compassOffset(example) in 5..20)
        check(displayBearing(35990, 2) == 190 && displayBearing(100, -2) == 35900)
        check(displayBearing(36000, 0) == 0)
        send("locate")
        val deadline = SystemClock.elapsedRealtime() + 22500
        var fixed = false
        while (SystemClock.elapsedRealtime() < deadline) {
            send("watch")
            val state = await { it[27] != 0 }
            if (state[27] == 2) {
                check(state[28] > 0 && state[29] in 0..30)
                fixed = true
                break
            }
            check(state[27] == 1) { "Unexpected single fix status " + state[27] }
            SystemClock.sleep(350)
        }
        check(fixed)
        send("motion")
        val live = await { it[5] and 1 != 0 }
        if (live[4] and 8 != 0) {
            val corrected = await { it[5] and 512 != 0 }
            check(corrected[5] and 8 != 0 && corrected[15] in 0..35999)
        }
        send("forget")
        val forgotten = await { it[27] == 0 }
        check(forgotten[5] and 512 == 0 && forgotten.sliceArray(28..30).all { it == 0 })
        send("watch")
        await { it[5] == 0 }
        samples.clear()
        send("locate")
        send("forget")
        await { it[27] == 0 }
        SystemClock.sleep(500)
        send("watch")
        check(await { true }.sliceArray(27..30).all { it == 0 })
        send("locate")
        val expiry = SystemClock.elapsedRealtime() + 55000
        var seen = false
        var expired = false
        while (SystemClock.elapsedRealtime() < expiry) {
            send("watch")
            val next = await { it[27] != 0 }
            if (next[27] == 2) seen = true
            if (next[27] == 7) {
                check(seen && next.sliceArray(28..30).all { it == 0 } && next[5] and 512 == 0)
                expired = true
                break
            }
            check(next[27] == 1 || next[27] == 2)
            SystemClock.sleep(600)
        }
        check(expired)
        send("stop")
        cleared()
        send("watch")
        check(await { true }.sliceArray(27..30).all { it == 0 })
        send("stop")
        cleared()
    } else {
        // Simulate losing focus to the permission dialog and returning without consent.
        var count = 0
        runOnMainSync { session.hub.askPermission = { ++count; true } }
        send("locate")
        await { it[27] == 0 }
        runOnMainSync {
            check(count == 1)
            session.hub.foreground(false)
            session.hub.permissionResult(false)
        }
        cleared()
        send("watch")
        check(samples.poll(250, TimeUnit.MILLISECONDS) == null)
        runOnMainSync { session.hub.foreground(true) }
        send("watch")
        check(await { it[27] == 3 }.sliceArray(28..30).all { it == 0 })
        send("stop")
        cleared()
        runOnMainSync { check(count == 1) }
    }
}
