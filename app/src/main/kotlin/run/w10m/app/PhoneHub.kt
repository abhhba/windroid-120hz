package run.w10m.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.os.CancellationSignal
import android.os.Handler
import android.os.SystemClock
import kotlin.math.roundToInt

// Android's model uses east-positive degrees. A coarse grid and whole-degree
// adjustment suffice for the on-screen dial. No fix is retained or sent to Windows.
internal fun compassOffset(location: Location): Int? {
    if (location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return null
    val field = GeomagneticField(location.latitude.roundToInt().toFloat(), location.longitude.roundToInt().toFloat(),
        0f, System.currentTimeMillis())
    return field.declination.takeIf { it.isFinite() }?.roundToInt()
}

internal fun displayBearing(magnetic: Int, east: Int) = Math.floorMod(magnetic + east * 100, 36000)

/**
 * Device+ has a short lease on the visible phone. As in iDroid's MotionLink, an app
 * that vanishes without unsubscribing stops getting readings after a short silence.
 * All operations and callbacks run on the main thread. There is no sample history.
 */
internal class PhoneHub(private val context: Context, private val main: Handler, private val send: (String) -> Unit) {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val locations = context.getSystemService(LocationManager::class.java)
    val systemSensors = PhoneSensors(context, main, send)
    private val types = phoneSensorTypes
    private val sensors by lazy { types.map(manager::getDefaultSensor) }
    private val values = IntArray(32)
    private val times = LongArray(types.size)
    private val rotation = FloatArray(9)
    private val angles = FloatArray(3)
    private val offsets = intArrayOf(6, 9, 12, 15, 18, 19, 20, 21, 24)
    private val factors = intArrayOf(100, 1000, 100, 100, 1, 10, 10, 100, 100)
    private var reading = false
    private var visible = false
    private var leased = false
    private var due = 0L
    private var fixTime = 0L
    private var northOffset: Int? = null
    private var cancellation: CancellationSignal? = null
    private var awaitingPermission = false
    private var granted = false
    private var retryUntil = 0L
    private val expire = Runnable { stop() }
    private var timeout: Runnable? = null
    var askPermission: () -> Boolean = { false }
    var showNetwork: () -> Unit = {}
    var network = 0
        set(value) {
            if (value == field) return
            field = value
            onNetworkChanged()
            publish()
        }
    var onNetworkChanged: () -> Unit = {}
    var displayHz = 0
    val sensorCount get() = sensors.count { it != null }

    private val listener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        override fun onSensorChanged(event: SensorEvent) {
            if (!reading || !visible || !leased) return
            val i = types.indexOf(event.sensor.type)
            if (i < 0 || event.timestamp <= times[i]) return
            val n = if (i in 4..6) 1 else 3
            if (event.values.size < n) return
            val sample = if (i == 3) {
                SensorManager.getRotationMatrixFromVector(rotation, event.values)
                SensorManager.getOrientation(rotation, angles)
                for (j in angles.indices) angles[j] = Math.toDegrees(angles[j].toDouble()).toFloat()
                if (angles[0] < 0) angles[0] += 360f
                angles
            } else event.values
            for (j in 0 until n) if (!sample[j].isFinite()) return
            for (j in 0 until n) values[offsets[i] + j] = (sample[j] * factors[i]).roundToInt()
            times[i] = event.timestamp
            val now = SystemClock.elapsedRealtime()
            if (now >= due) {
                due = now + 100
                publish()
            }
        }
    }

    fun foreground(yes: Boolean) {
        visible = yes
        systemSensors.foreground(yes)
        if (!yes) stop()
    }

    fun end() {
        reset()
        systemSensors.end()
        network = 0
    }

    fun disconnected() {
        reset()
        systemSensors.disconnected()
    }

    fun blockSensors() {
        systemSensors.end()
        motion(false)
        publish()
    }

    private fun reset() {
        stop()
        awaitingPermission = false
        retryUntil = 0
        granted = false
    }

    fun take(request: String) {
        if (request == "stop") {
            retryUntil = 0
            awaitingPermission = false
            return stop()
        }
        if (!visible) return
        if (request == "network") return showNetwork()
        if (request == "forget") {
            awaitingPermission = false
            retryUntil = 0
            granted = false
            clearFix()
            publish()
            return
        }
        if (request != "watch" && request != "motion" && request != "locate") return
        leased = true
        main.removeCallbacks(expire)
        main.postDelayed(expire, 2500)
        if (request != "locate") motion(request == "motion" && systemSensors.enabled)
        if (request == "locate") {
            retryUntil = 0
            locate(ask = true)
        } else if (retryUntil > SystemClock.elapsedRealtime()) {
            retryUntil = 0
            if (granted) locate(ask = false) else values[27] = 3
        }
        publish()
    }

    private fun motion(yes: Boolean) {
        if (yes == reading) return
        reading = yes
        if (yes) {
            sensors.filterNotNull().forEach { sensor ->
                runCatching { manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI, main) }
            }
        } else {
            manager.unregisterListener(listener)
            times.fill(0)
            values.fill(0, 5, 27)
        }
    }

    private fun stop() {
        main.removeCallbacks(expire)
        motion(false)
        clearFix()
        values.fill(0)
        if (leased) send("H clear")
        leased = false
    }

    private fun cancelProvider() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        val signal = cancellation
        cancellation = null
        signal?.cancel()
    }

    private fun clearFix() {
        cancelProvider()
        fixTime = 0L
        northOffset = null
        values.fill(0, 27, 31)
    }

    fun permissionResult(allowed: Boolean) {
        if (!awaitingPermission) return
        awaitingPermission = false
        // Grant dialogs temporarily pause the activity. Wait for Device+ to be visible again.
        granted = allowed
        retryUntil = SystemClock.elapsedRealtime() + 8000
    }

    private fun locate(ask: Boolean) {
        if (awaitingPermission || cancellation != null) return
        clearFix()
        if (!locations.isLocationEnabled) return finishLocation(4)
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!coarse && !fine) {
            if (!ask) return finishLocation(3)
            awaitingPermission = true
            if (!askPermission()) {
                awaitingPermission = false
                finishLocation(3)
            }
            return
        }
        // A present, enabled fused provider can still be silent, particularly with
        // approximate access. Share one deadline across providers, one at a time.
        val providers = listOfNotNull(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER.takeIf { fine }).filter {
            locations.hasProvider(it) && locations.isProviderEnabled(it)
        }
        if (providers.isEmpty()) return finishLocation(5)
        values[27] = 1
        requestFix(providers, fine, SystemClock.elapsedRealtime() + 20000)
    }

    private fun requestFix(providers: List<String>, fine: Boolean, deadline: Long) {
        if (!leased || !visible) return
        if (!locations.isLocationEnabled) return finishLocation(4)
        val remaining = deadline - SystemClock.elapsedRealtime()
        if (providers.isEmpty() || remaining <= 0) return finishLocation(6)
        val provider = providers.first()
        val duration = when {
            providers.size == 1 -> remaining
            fine && provider == LocationManager.FUSED_PROVIDER -> minOf(remaining, 10000L)
            else -> minOf(remaining, 4000L)
        }
        val signal = CancellationSignal()
        cancellation = signal
        val next = Runnable {
            if (signal === cancellation) {
                cancelProvider()
                requestFix(providers.drop(1), fine, deadline)
            }
        }
        val request = LocationRequest.Builder(1000L).setDurationMillis(duration)
            .setQuality(if (fine) LocationRequest.QUALITY_HIGH_ACCURACY else LocationRequest.QUALITY_BALANCED_POWER_ACCURACY).build()
        timeout = next
        main.postDelayed(next, duration)
        try {
            locations.getCurrentLocation(provider, request, signal, context.mainExecutor) { result ->
                if (signal !== cancellation || !leased || !visible) return@getCurrentLocation
                if (SystemClock.elapsedRealtime() >= deadline) return@getCurrentLocation finishLocation(6)
                if (result == null || !result.hasAccuracy() || !result.accuracy.isFinite() || result.accuracy < 0 ||
                    SystemClock.elapsedRealtimeNanos() - result.elapsedRealtimeNanos !in 0 until 30_000_000_000L)
                    next.run()
                else accept(result)
            }
        } catch (_: SecurityException) {
            finishLocation(3)
        } catch (_: IllegalArgumentException) {
            next.run()
        }
    }

    /** Only metadata and a dial reading cross the link. Do not log or keep the Location. */
    private fun accept(location: Location) {
        fixTime = location.elapsedRealtimeNanos
        northOffset = compassOffset(location)
        values[28] = location.accuracy.roundToInt().coerceAtLeast(1)
        values[30] = if (location.hasSpeed() && location.speed.isFinite()) (location.speed * 100).roundToInt() else -1
        finishLocation(2)
    }

    private fun finishLocation(status: Int) {
        cancelProvider()
        values[27] = status
        publish()
    }

    private fun publish() {
        if (!leased || !visible) return
        val now = SystemClock.elapsedRealtimeNanos()
        values[0] = 1
        // Bits 24..26 are the Device+ UI language. Bits 16..23 carry battery status.
        val language = when (context.resources.configuration.locales[0].language) {
            "zh" -> 1
            "ja" -> 2
            "ko" -> 3
            "fr" -> 4
            "de" -> 5
            else -> 0
        }
        values[1] = network or (language shl 24)
        values[2] = displayHz
        // A negative availability mask means the privacy switch is off. This
        // differs from having no hardware, or a reader waiting for its first sample.
        values[4] = if (systemSensors.enabled) 0 else -1
        values[5] = 0
        for (i in types.indices) {
            if (sensors[i] != null) values[4] = values[4] or (1 shl i)
            // On-change sensors can legitimately keep a value while motion readings age out.
            if (times[i] != 0L && (i in 4..6 || now - times[i] in 0..1_000_000_000L)) {
                values[5] = values[5] or (1 shl i)
            } else {
                values.fill(0, offsets[i], offsets[i] + if (i in 4..6) 1 else 3)
            }
        }
        if (fixTime != 0L) {
            values[29] = ((now - fixTime) / 1_000_000_000).toInt().coerceAtLeast(0)
            if (values[29] >= 30) {
                clearFix()
                values[27] = 7
            }
        }
        values[31] = if (times[0] == 0L) -1 else ((now - times[0]) / 1_000_000).toInt().coerceAtLeast(0)
        // Never change the source angle. A repeated poll must not add the
        // declination twice, and clearing the fix must restore magnetic heading.
        val result = if (values[5] and 8 == 0) values else values.copyOf().apply {
            if (northOffset != null) this[5] = this[5] or 512
            this[15] = displayBearing(this[15], northOffset ?: 0)
        }
        send(result.joinToString(" ", prefix = "H "))
    }
}
