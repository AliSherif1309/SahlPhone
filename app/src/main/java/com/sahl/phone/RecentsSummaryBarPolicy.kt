package com.sahl.phone

import android.content.Context
import android.content.SharedPreferences

/**
 * Preference and visibility policy for the collapsible "This week" summary bar
 * at the top of the Recents list.
 */
object RecentsSummaryBarPolicy {
    const val PREF_KEY = "recents_summary_bar"
    const val DEFAULT_ENABLED = true

    fun isEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(PREF_KEY, DEFAULT_ENABLED)

    fun isEnabled(context: Context): Boolean =
        isEnabled(Sahl.prefs(context))

    fun setEnabled(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit().putBoolean(PREF_KEY, enabled).apply()
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        setEnabled(Sahl.prefs(context), enabled)
    }

    fun shouldShowSummaryBar(
        enabled: Boolean,
        recentFilter: Int,
        dateFilter: Int,
        recentQuery: String,
        weekHasCalls: Boolean
    ): Boolean =
        enabled && recentFilter == 0 && dateFilter == 0 && recentQuery.isBlank() && weekHasCalls
}
