package run.w10m.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import java.util.TimeZone

/**
 * What Windows cannot learn from Android by itself, as lines for the kernel (kernel/src/win32k/host.cpp). `tell` gets
 * each of them when it changes, and all of them after start().
 *
 * `B percent plugged charging`: the battery; percent is -1 on a device without one.
 * `N kind metered validated interface change`: the default network. kind is none, wifi, cell, eth or other; validated is 1
 * if the internet is behind it, by Android's word or by [Internet]'s; interface is its name or -. The kernel reads the
 * addresses itself; change is another number whenever they may be others.
 * `Z zone`: the time zone, as Europe/Berlin. The same line again after the clock was set.
 */
class Device(private val context: Context, private val main: Handler, private val tell: (String) -> Unit,
             private val status: (Int) -> Unit = {}) {
    private val network = context.getSystemService(ConnectivityManager::class.java)
    private var battery = ""

    private val broadcasts = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) battery(intent) else zone()
        }
    }

    // All calls come on the main thread, for one network after the other.
    private val networks = object : ConnectivityManager.NetworkCallback() {
        private var now: Network? = null
        private var can: NetworkCapabilities? = null
        private var name = "-"
        private var blocked = false
        private var privateDns = false
        private var change = 0
        private var said = ""
        val internet = Internet(main, ::say)

        override fun onAvailable(network: Network) {
            now = network
            can = null
            blocked = false
            privateDns = false
            name = "-"
            change++
            internet.doubt(null)
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (network != now) return
            can = capabilities
            validate()
        }

        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
            if (network != now || this.blocked == blocked) return
            this.blocked = blocked
            change++
            validate()
        }

        private fun validate() {
            val capabilities = can ?: return
            // Of a page to sign in Android is sure.
            val doubt = !blocked && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            internet.doubt(now.takeIf { doubt })
            say()
        }

        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            if (network != now) return
            name = properties.interfaceName ?: "-"
            privateDns = properties.isPrivateDnsActive
            change++
            internet.again()
            say()
        }

        override fun onLost(network: Network) {
            if (network == now) none()
        }

        fun none() {
            now = null
            can = null
            blocked = false
            privateDns = false
            name = "-"
            change++
            internet.doubt(null)
            say()
        }

        private fun say() {
            // Between a network and what it can do there is a moment; the next call comes at once.
            if (now != null && can == null) return
            val c = can
            val flags = networkFlags(c, blocked, privateDns, internet.found)
            status(flags)
            val kind = when {
                blocked || c == null -> "none"
                // Android can report both the VPN and its physical transport. Describe
                // the radio to Windows but retain the default link interface (including
                // a tunnel) for traffic. DNS and sockets continue to use Android policy.
                flags and 7 == 1 -> "wifi"
                flags and 7 == 2 -> "cell"
                flags and 7 == 3 -> "eth"
                else -> "other"
            }
            val line = "N $kind ${bit(flags and 32 != 0)} ${bit(flags and 16 != 0)} $name $change"
            if (line != said) tell(line)
            said = line
        }
    }

    fun start() {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED)
        filter.addAction(Intent.ACTION_TIME_CHANGED)
        // The battery's is sticky: it is there at once.
        context.registerReceiver(broadcasts, filter, null, main)?.let(::battery)
        zone()
        if (network.activeNetwork == null) networks.none()
        network.registerDefaultNetworkCallback(networks, main)
    }

    fun stop() {
        context.unregisterReceiver(broadcasts)
        network.unregisterNetworkCallback(networks)
        networks.internet.seen(false)
        networks.internet.doubt(null)
    }

    /** Whether the screen of Windows is to be seen. */
    fun seen(yes: Boolean) = networks.internet.seen(yes)

    private fun battery(intent: Intent) {
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
        val present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) && scale > 0
        val percent = if (present) intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale else -1
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val charging = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_CHARGING
        val line = "B $percent ${bit(plugged)} ${bit(charging)}"
        // Android tells of each change of the voltage, too.
        if (line != battery) tell(line)
        battery = line
    }

    private fun zone() {
        // The default of a running process may be the old one.
        TimeZone.setDefault(null)
        tell("Z ${TimeZone.getDefault().id}")
    }

    private fun bit(yes: Boolean) = if (yes) 1 else 0

    internal companion object {
        fun networkFlags(c: NetworkCapabilities?, blocked: Boolean, privateDns: Boolean, fallback: Boolean): Int {
            if (c == null) return 0
            return classify(c::hasTransport, c::hasCapability, blocked, privateDns, fallback)
        }

        internal fun classify(transport: (Int) -> Boolean, capability: (Int) -> Boolean,
                              blocked: Boolean, privateDns: Boolean, fallback: Boolean): Int {
            var flags = when {
                transport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
                transport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
                transport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 3
                else -> 4
            }
            if (transport(NetworkCapabilities.TRANSPORT_VPN)) flags = flags or 8
            val portal = capability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            if (!blocked && !portal && (capability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) || fallback)) flags = flags or 16
            if (!capability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) flags = flags or 32
            if (blocked) flags = flags or 64
            if (portal) flags = flags or 128
            if (privateDns) flags = flags or 256
            return flags
        }
    }
}
