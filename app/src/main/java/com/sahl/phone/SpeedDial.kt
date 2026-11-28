package com.sahl.phone

import android.content.Context
import org.json.JSONObject

/** Speed dial slots 2..9 for long-press on the dialpad. */
object SpeedDial {
    private fun map(c: Context): JSONObject =
        try { JSONObject(Sahl.prefs(c).getString("speed_dial", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    /** Returns (number, name) or null if empty. */
    fun get(c: Context, digit: Char): Pair<String, String>? {
        val obj = map(c).optJSONObject(digit.toString()) ?: return null
        val num = obj.optString("n").ifEmpty { return null }
        val name = obj.optString("nm").ifEmpty { num }
        return num to name
    }

    fun set(c: Context, digit: Char, number: String, name: String) {
        val j = map(c).put(digit.toString(), JSONObject().put("n", number).put("nm", name))
        Sahl.prefs(c).edit().putString("speed_dial", j.toString()).apply()
    }

    fun clear(c: Context, digit: Char) {
        val j = map(c)
        j.remove(digit.toString())
        Sahl.prefs(c).edit().putString("speed_dial", j.toString()).apply()
    }
}
