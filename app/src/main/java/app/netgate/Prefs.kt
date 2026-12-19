package app.netgate

import android.content.Context

/** All settings live in one small SharedPreferences file. Nothing leaves the phone. */
class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("netgate", Context.MODE_PRIVATE)

    /** Master switch for the firewall. */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) { sp.edit().putBoolean("enabled", v).apply() }

    /** Packages the user chose to block. */
    var blocked: Set<String>
        get() = HashSet(sp.getStringSet("blocked", emptySet()) ?: emptySet())
        set(v) { sp.edit().putStringSet("blocked", HashSet(v)).apply() }

    /** Only enforce blocks inside the daily time window. */
    var scheduleEnabled: Boolean
        get() = sp.getBoolean("schedule", false)
        set(v) { sp.edit().putBoolean("schedule", v).apply() }

    /** Window start/end as minutes after midnight (default 08:00 - 17:00). */
    var startMinutes: Int
        get() = sp.getInt("start", 8 * 60)
        set(v) { sp.edit().putInt("start", v).apply() }

    var endMinutes: Int
        get() = sp.getInt("end", 17 * 60)
        set(v) { sp.edit().putInt("end", v).apply() }

    /** Block only while on mobile data; apps work normally on Wi-Fi. */
    var mobileOnly: Boolean
        get() = sp.getBoolean("mobileOnly", false)
        set(v) { sp.edit().putBoolean("mobileOnly", v).apply() }

    /** Experimental: block through ADB shell commands instead of the local VPN. */
    var shellMode: Boolean
        get() = sp.getBoolean("shellMode", false)
        set(v) { sp.edit().putBoolean("shellMode", v).apply() }

    /** Packages currently blocked through shell commands (so we can undo them). */
    var shellBlocked: Set<String>
        get() = HashSet(sp.getStringSet("shellBlocked", emptySet()) ?: emptySet())
        set(v) { sp.edit().putStringSet("shellBlocked", HashSet(v)).apply() }
}
