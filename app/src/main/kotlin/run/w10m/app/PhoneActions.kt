package run.w10m.app

import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.widget.Toast

internal object PhoneActions {
    fun locked(activity: Activity) = activity.getSystemService(ActivityManager::class.java).lockTaskModeState

    fun internet(activity: Activity) {
        if (locked(activity) != ActivityManager.LOCK_TASK_MODE_NONE) {
            Toast.makeText(activity, R.string.phone_exit_first, Toast.LENGTH_LONG).show()
            return
        }
        for (action in listOf(Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS)) {
            try {
                activity.startActivity(Intent(action))
                return
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        Toast.makeText(activity, R.string.phone_no_panel, Toast.LENGTH_LONG).show()
    }

    fun networkLabel(a: Activity, flags: Int): String {
        val names = intArrayOf(R.string.phone_offline, R.string.phone_wifi, R.string.phone_mobile,
            R.string.phone_ethernet, R.string.phone_other)
        if (flags and 7 !in 1..4) return a.getString(R.string.phone_offline)
        return buildList {
            add(a.getString(names[flags and 7]))
            if (flags and 8 != 0) add("VPN")
            add(a.getString(when {
                flags and 64 != 0 -> R.string.phone_blocked
                flags and 128 != 0 -> R.string.phone_portal
                flags and 16 != 0 -> R.string.phone_connected
                else -> R.string.phone_unknown
            }))
            if (flags and 32 != 0) add(a.getString(R.string.phone_metered))
            if (flags and 256 != 0) add(a.getString(R.string.phone_dns))
        }.joinToString(" · ")
    }
}
