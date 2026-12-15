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

    var appId: String
        get() = sp.getString("appId", "") ?: ""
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

    fun clearHistory() { sp.edit().putString("sessions", "[]").apply() }
}
