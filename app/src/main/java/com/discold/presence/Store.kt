package com.discold.presence

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Session(val pkg: String, val name: String, val start: Long, val end: Long)

/** All local state. Nothing here leaves the phone. */
class Store(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("discold", Context.MODE_PRIVATE)

    var tracked: Set<String>
        get() = HashSet(sp.getStringSet("tracked", emptySet()) ?: emptySet())
        set(v) { sp.edit().putStringSet("tracked", HashSet(v)).apply() }

    var trackingOn: Boolean
        get() = sp.getBoolean("trackingOn", true)
        set(v) { sp.edit().putBoolean("trackingOn", v).apply() }

    var displayName: String
        get() = sp.getString("name", "Player") ?: "Player"
        set(v) { sp.edit().putString("name", v).apply() }

    var wpPreset: Int
        get() = sp.getInt("wpPreset", 0)
        set(v) { sp.edit().putInt("wpPreset", v).apply() }

    var wpDim: Int
        get() = sp.getInt("wpDim", 60)
        set(v) { sp.edit().putInt("wpDim", v).apply() }

    var minSessionMs: Long
        get() = sp.getLong("minSessionMs", 10_000L)
        set(v) { sp.edit().putLong("minSessionMs", v).apply() }
    var graceMs: Long
        get() = sp.getLong("graceMs", 30_000L)
        set(v) { sp.edit().putLong("graceMs", v).apply() }
    var showNotif: Boolean
        get() = sp.getBoolean("showNotif", true)
        set(v) { sp.edit().putBoolean("showNotif", v).apply() }
    var presenceName: Boolean
        get() = sp.getBoolean("presenceName", true)
        set(v) { sp.edit().putBoolean("presenceName", v).apply() }
    var presenceTimer: Boolean
        get() = sp.getBoolean("presenceTimer", true)
        set(v) { sp.edit().putBoolean("presenceTimer", v).apply() }

    var presenceOn: Boolean
        get() = sp.getBoolean("presenceOn", true)
        set(v) { sp.edit().putBoolean("presenceOn", v).apply() }

    var appId: String
        get() = (sp.getString("appId", "") ?: "").ifBlank { DEFAULT_APP_ID }
        set(v) { sp.edit().putString("appId", v).apply() }

    // Current live session (written by TrackerService, read by the UI)
    var curPkg: String?
        get() = sp.getString("curPkg", null)
        set(v) { sp.edit().putString("curPkg", v).apply() }
    var curName: String
        get() = sp.getString("curName", "") ?: ""
        set(v) { sp.edit().putString("curName", v).apply() }
    var curStart: Long
        get() = sp.getLong("curStart", 0L)
        set(v) { sp.edit().putLong("curStart", v).apply() }
    var curLastSeen: Long
        get() = sp.getLong("curLastSeen", 0L)
        set(v) { sp.edit().putLong("curLastSeen", v).apply() }

    // Tracker engine state (survives the service being killed)
    var processedUntil: Long
        get() = sp.getLong("processedUntil", 0L)
        set(v) { sp.edit().putLong("processedUntil", v).apply() }
    var resumedJson: String
        get() = sp.getString("resumed", "{}") ?: "{}"
        set(v) { sp.edit().putString("resumed", v).apply() }
    var openJson: String
        get() = sp.getString("open", "{}") ?: "{}"
        set(v) { sp.edit().putString("open", v).apply() }
    var lastSync: Long
        get() = sp.getLong("lastSync", 0L)
        set(v) { sp.edit().putLong("lastSync", v).apply() }

    /** If the newest saved session of [pkg] ended within [graceMs] before [ts], remove it and return its start. */
    @Synchronized
    fun popRecent(pkg: String, ts: Long, graceMs: Long): Long? {
        val arr = JSONArray(sp.getString("sessions", "[]"))
        val n = arr.length()
        if (n == 0) return null
        val last = arr.getJSONObject(n - 1)
        if (last.getString("p") != pkg || ts - last.getLong("e") > graceMs) return null
        val start = last.getLong("s")
        val kept = JSONArray()
        for (i in 0 until n - 1) kept.put(arr.get(i))
        sp.edit().putString("sessions", kept.toString()).apply()
        return start
    }

    fun clearCurrent() {
        sp.edit().remove("curPkg").remove("curName").putLong("curStart", 0L).putLong("curLastSeen", 0L).apply()
    }

    @Synchronized
    fun addSession(s: Session) {
        val arr = JSONArray(sp.getString("sessions", "[]"))
        arr.put(JSONObject().put("p", s.pkg).put("n", s.name).put("s", s.start).put("e", s.end))
        val trimmed = JSONArray()
        val from = maxOf(0, arr.length() - 1000)
        for (i in from until arr.length()) trimmed.put(arr.get(i))
        sp.edit().putString("sessions", trimmed.toString()).apply()
    }

    @Synchronized
    fun sessions(): List<Session> {
        val arr = JSONArray(sp.getString("sessions", "[]"))
        val out = ArrayList<Session>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(Session(o.getString("p"), o.getString("n"), o.getLong("s"), o.getLong("e")))
        }
        return out
    }

    /** Cached game icon URL. Returns null when unknown or when a recent lookup failed. */
    fun iconUrl(pkg: String): String? {
        val v = sp.getString("icon_$pkg", null) ?: return null
        if (v.startsWith("none:")) return null
        return v
    }
    fun iconRetryDue(pkg: String): Boolean {
        val v = sp.getString("icon_$pkg", null) ?: return true
        if (!v.startsWith("none:")) return false
        val at = v.removePrefix("none:").toLongOrNull() ?: 0L
        return System.currentTimeMillis() - at > 6 * 3600_000L
    }
    fun setIconUrl(pkg: String, url: String?) {
        sp.edit().putString("icon_$pkg", url ?: ("none:" + System.currentTimeMillis())).apply()
    }

    fun clearHistory() { sp.edit().putString("sessions", "[]").apply() }

    companion object {
        /** Public Discord application ID (not a secret). */
        const val DEFAULT_APP_ID = "1574873047037386822"
    }
}
