package app.netgate

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * Decides what should be blocked right now and makes it happen.
 * Call [apply] whenever a setting changes, after boot, or when the schedule alarm fires.
 */
object Engine {
    private val io = Executors.newSingleThreadExecutor()

    /** True when "now" is inside the schedule window (or no schedule is set). */
    fun inWindow(p: Prefs): Boolean {
        if (!p.scheduleEnabled) return true
        val c = Calendar.getInstance()
        val now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val s = p.startMinutes
        val e = p.endMinutes
        return if (s <= e) now in s until e else (now >= s || now < e)
    }

    /** Packages that must be blocked at this moment (ignores Wi-Fi/mobile; the service handles that). */
    fun activeBlocked(p: Prefs): Set<String> =
        if (p.enabled && inWindow(p)) p.blocked else emptySet()

    fun apply(context: Context) {
        val app = context.applicationContext
        val p = Prefs(app)
        scheduleNext(app, p)
        val target = activeBlocked(p)

        if (p.shellMode) {
            BlockVpnService.instance?.shutdown()
            io.execute { ShellBlock.sync(app, target) }
            return
        }

        // VPN mode: first undo anything left over from shell mode.
        if (p.shellBlocked.isNotEmpty() && AdbState.connected) {
            io.execute { ShellBlock.sync(app, emptySet()) }
        }
        if (target.isEmpty()) {
            BlockVpnService.instance?.shutdown()
        } else if (VpnService.prepare(app) == null) {
            try {
                app.startService(Intent(app, BlockVpnService::class.java))
            } catch (e: Exception) {
                AdbState.log("Could not start VPN: ${e.message}")
            }
        } else {
            AdbState.log("VPN permission missing - open NetGate once and allow it.")
        }
    }

    // ---- schedule alarm -------------------------------------------------

    private fun scheduleNext(ctx: Context, p: Prefs) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, ScheduleReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        if (!p.enabled || !p.scheduleEnabled) {
            am.cancel(pi)
            return
        }
        val t = minOf(nextAt(p.startMinutes), nextAt(p.endMinutes))
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
    }

    private fun nextAt(minutes: Int): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, minutes / 60)
        c.set(Calendar.MINUTE, minutes % 60)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis() + 1000) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }
}

/** Fires at the start/end of the schedule window. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Engine.apply(context)
    }
}

/** Re-applies the rules after the phone restarts. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Engine.apply(context)
    }
}

/**
 * EXPERIMENTAL: blocks apps with shell commands (needs ADB connected).
 * This does not use the VPN slot, but the command only exists on newer Android versions.
 * Results are written to the log on the ADB tab so you can see if your phone accepts it.
 */
object ShellBlock {
    private val pkgRegex = Regex("^[A-Za-z0-9._]+$")

    private fun failed(out: String): Boolean {
        val o = out.lowercase()
        return o.contains("exception") || o.contains("unknown") ||
            o.contains("not found") || o.contains("error")
    }

    @Synchronized
    fun sync(ctx: Context, target: Set<String>) {
        val p = Prefs(ctx)
        val current = p.shellBlocked
        if (target == current) return
        if (!AdbState.connected) {
            AdbState.log("Shell blocking needs ADB. Open the ADB tab and connect.")
            return
        }
        val now = HashSet(current)
        try {
            if (target.isNotEmpty()) {
                Shell.run(ctx, "cmd connectivity set-chain3-enabled true")
            }
            for (pkg in target - current) {
                if (!pkgRegex.matches(pkg)) continue
                val out = Shell.run(ctx, "cmd connectivity set-package-networking-enabled false $pkg")
                if (failed(out)) AdbState.log("block $pkg failed: $out") else now.add(pkg)
            }
            for (pkg in current - target) {
                if (!pkgRegex.matches(pkg)) continue
                val out = Shell.run(ctx, "cmd connectivity set-package-networking-enabled true $pkg")
                if (failed(out)) AdbState.log("unblock $pkg failed: $out") else now.remove(pkg)
            }
        } catch (e: Exception) {
            AdbState.log("Shell blocking error: ${e.message}")
        }
        p.shellBlocked = now
    }
}
