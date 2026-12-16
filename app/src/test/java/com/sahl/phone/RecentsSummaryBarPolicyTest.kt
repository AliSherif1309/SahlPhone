package com.sahl.phone

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentsSummaryBarPolicyTest {

    @Test
    fun defaultsToEnabledWithExpectedKey() {
        assertEquals("recents_summary_bar", RecentsSummaryBarPolicy.PREF_KEY)
        assertTrue(RecentsSummaryBarPolicy.DEFAULT_ENABLED)

        val prefs = InMemorySharedPreferences()
        assertTrue(RecentsSummaryBarPolicy.isEnabled(prefs))
    }

    @Test
    fun setEnabledPersistsToggleState() {
        val prefs = InMemorySharedPreferences()

        RecentsSummaryBarPolicy.setEnabled(prefs, false)
        assertFalse(RecentsSummaryBarPolicy.isEnabled(prefs))

        RecentsSummaryBarPolicy.setEnabled(prefs, true)
        assertTrue(RecentsSummaryBarPolicy.isEnabled(prefs))
    }

    @Test
    fun shouldShowSummaryBarRequiresEnabledDefaultFiltersAndCalls() {
        assertTrue(
            RecentsSummaryBarPolicy.shouldShowSummaryBar(
                enabled = true,
                recentFilter = 0,
                dateFilter = 0,
                recentQuery = "",
                weekHasCalls = true
            )
        )
        assertTrue(
            RecentsSummaryBarPolicy.shouldShowSummaryBar(
                enabled = true,
                recentFilter = 0,
                dateFilter = 0,
                recentQuery = "   ",
                weekHasCalls = true
            )
        )
    }

    @Test
    fun shouldShowSummaryBarReturnsFalseWhenDisabledOrFilteredOrEmpty() {
        assertFalse(
            RecentsSummaryBarPolicy.shouldShowSummaryBar(
                enabled = false,
                recentFilter = 0,
                dateFilter = 0,
                recentQuery = "",
                weekHasCalls = true
            )
        )
        assertFalse(
            RecentsSummaryBarPolicy.shouldShowSummaryBar(
                enabled = true,
                recentFilter = 1,
                dateFilter = 0,
                recentQuery = "",
                weekHasCalls = true
            )
        )
        assertFalse(
            RecentsSummaryBarPolicy.shouldShowSummaryBar(
                enabled = true,
                recentFilter = 0,
                dateFilter = 2,
                recentQuery = "",
                weekHasCalls = true
            )
        )
        assertFalse(
            RecentsSummaryBarPolicy.shouldShowSummaryBar(
                enabled = true,
                recentFilter = 0,
                dateFilter = 0,
                recentQuery = "Ali",
                weekHasCalls = true
            )
        )
        assertFalse(
            RecentsSummaryBarPolicy.shouldShowSummaryBar(
                enabled = true,
                recentFilter = 0,
                dateFilter = 0,
                recentQuery = "",
                weekHasCalls = false
            )
        )
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val values = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            values[key] as? MutableSet<String> ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EditorImpl()

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clear = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }

            override fun clear(): SharedPreferences.Editor = apply { clear = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clear) values.clear()
                for ((k, v) in pending) {
                    if (v == null) values.remove(k) else values[k] = v
                }
                pending.clear()
                clear = false
            }
        }
    }
}
