package com.sahl.phone

import android.content.Context
import android.telecom.PhoneAccountHandle
import org.json.JSONObject

/** Remembers the user's preferred SIM per phone number (and optionally per group). */
object SimMemory {
    fun enabled(c: Context) = Sahl.prefs(c).getBoolean("sim_memory", true)

    private fun map(c: Context): JSONObject =
        try { JSONObject(Sahl.prefs(c).getString("sim_num", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    fun remember(c: Context, number: String, handleId: String) {
        val k = Norm.phoneKey(number)
        if (k.isEmpty() || handleId.isBlank()) return
        val j = map(c).put(k, handleId)
        Sahl.prefs(c).edit().putString("sim_num", j.toString()).apply()
    }

    fun preferred(c: Context, number: String, accounts: List<PhoneAccountHandle>): PhoneAccountHandle? {
        if (!enabled(c) || accounts.size < 2) return null
        val k = Norm.phoneKey(number)
        if (k.isEmpty()) return null
        val id = map(c).optString(k).ifEmpty { return null }
        return accounts.firstOrNull { it.id == id }
    }

    fun badge(c: Context, number: String, accounts: List<PhoneAccountHandle>): String? {
        val h = preferred(c, number, accounts) ?: return null
        val idx = accounts.indexOf(h)
        return if (idx >= 0) Sahl.wrap(c).getString(R.string.sim_n, idx + 1) else null
    }
}
