package com.sahl.phone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneToolsHubTest {

    @Test
    fun backupRoundTrip_preservesAllPreferenceTypesAndValues() {
        val original: Map<String, Any> = linkedMapOf(
            "slide_to_answer" to true,
            "prayer_silence" to false,
            "prayer_minutes" to 20,
            "last_weekly_ts" to 1_733_416_000_123L,
            "custom_scale" to 1.25f,
            "lang" to "ar",
            "cc" to "974",
            "call_notes" to """{"55123456":{"1700000000000":"متابعة الاجتماع"}}""",
            "speed_dial" to """{"2":{"n":"+97455123456","l":"Ahmed"}}""",
            "sim_num" to """{"55123456":"sim_1"}""",
            "replies" to "I'll call you back\nفي اجتماع الآن",
            "fetched_names" to """{"55123456":"Ahmed Al-Mansoor"}""",
            "pinned_tags" to setOf("work", "family", "vip")
        )

        val json = PhoneBackup.exportJson(original, exportedAtMs = 1_733_416_000_000L)
        val root = JSONObject(json)
        assertEquals(PhoneBackup.SCHEMA_VERSION, root.getInt("schemaVersion"))
        assertEquals(PhoneBackup.APP_ID, root.getString("appId"))
        assertEquals(1_733_416_000_000L, root.getLong("exportedAt"))

        val parsed = PhoneBackup.parseBackup(json)
        assertTrue("Expected Ok parse result, got $parsed", parsed is PhoneBackup.ParseResult.Ok)
        val entries = (parsed as PhoneBackup.ParseResult.Ok).entries

        assertEquals(original.size, entries.size)
        assertEquals(true, entries["slide_to_answer"])
        assertTrue(entries["slide_to_answer"] is Boolean)

        assertEquals(false, entries["prayer_silence"])
        assertTrue(entries["prayer_silence"] is Boolean)

        assertEquals(20, entries["prayer_minutes"])
        assertTrue(entries["prayer_minutes"] is Int)

        assertEquals(1_733_416_000_123L, entries["last_weekly_ts"])
        assertTrue(entries["last_weekly_ts"] is Long)

        assertTrue(entries["custom_scale"] is Float)
        assertEquals(1.25f, entries["custom_scale"] as Float, 0.0001f)

        assertEquals("ar", entries["lang"])
        assertTrue(entries["lang"] is String)

        assertEquals(original["call_notes"], entries["call_notes"])
        assertEquals(original["speed_dial"], entries["speed_dial"])
        assertEquals(original["sim_num"], entries["sim_num"])
        assertEquals(original["replies"], entries["replies"])
        assertEquals(original["fetched_names"], entries["fetched_names"])

        assertTrue(entries["pinned_tags"] is Set<*>)
        assertEquals(setOf("work", "family", "vip"), entries["pinned_tags"])
    }

    @Test
    fun backupExportAndImport_skipsTransientCacheKeys() {
        val prefsWithCache: Map<String, Any> = linkedMapOf(
            "cc" to "974",
            "recents_cache" to """[{"n":"55551234"}]""",
            "recents_seen_at" to 1_733_400_000_000L,
            "crash" to "NullPointerException...",
            "lookup_cache" to "temp",
            "cache_contacts" to "temp",
            "tmp_state" to "temp"
        )

        val json = PhoneBackup.exportJson(prefsWithCache)
        val parsed = PhoneBackup.parseBackup(json) as PhoneBackup.ParseResult.Ok

        assertEquals(setOf("cc"), parsed.entries.keys)
        assertFalse(PhoneBackup.shouldIncludeKey("recents_cache"))
        assertFalse(PhoneBackup.shouldIncludeKey("recents_seen_at"))
        assertFalse(PhoneBackup.shouldIncludeKey("crash"))
        assertFalse(PhoneBackup.shouldIncludeKey("lookup_cache"))
        assertFalse(PhoneBackup.shouldIncludeKey("cache_contacts"))
        assertFalse(PhoneBackup.shouldIncludeKey("tmp_state"))
        assertFalse(PhoneBackup.shouldIncludeKey("   "))
        assertTrue(PhoneBackup.shouldIncludeKey("call_notes"))
        assertTrue(PhoneBackup.shouldIncludeKey("fetched_names"))
        assertTrue(PhoneBackup.shouldIncludeKey("speed_dial"))
    }

    @Test
    fun parseBackup_rejectsEmptyCorruptedWrongAppAndUnsupportedSchema() {
        assertTrue(PhoneBackup.parseBackup("") is PhoneBackup.ParseResult.Error)
        assertTrue(PhoneBackup.parseBackup("   \n  ") is PhoneBackup.ParseResult.Error)
        assertTrue(PhoneBackup.parseBackup("{not valid json") is PhoneBackup.ParseResult.Error)

        val wrongApp = """
            {"schemaVersion":1,"appId":"com.sahl.contacts","entries":{}}
        """.trimIndent()
        assertTrue(PhoneBackup.parseBackup(wrongApp) is PhoneBackup.ParseResult.Error)

        val futureSchema = """
            {"schemaVersion":2,"appId":"com.sahl.phone","entries":{}}
        """.trimIndent()
        assertTrue(PhoneBackup.parseBackup(futureSchema) is PhoneBackup.ParseResult.Error)

        val stringSchema = """
            {"schemaVersion":"1","appId":"com.sahl.phone","entries":{}}
        """.trimIndent()
        assertTrue(PhoneBackup.parseBackup(stringSchema) is PhoneBackup.ParseResult.Error)

        val missingEntries = """
            {"schemaVersion":1,"appId":"com.sahl.phone"}
        """.trimIndent()
        assertTrue(PhoneBackup.parseBackup(missingEntries) is PhoneBackup.ParseResult.Error)
    }

    @Test
    fun parseBackup_rejectsTypeMismatchAndUnknownType() {
        val mismatchedInt = """
            {
              "schemaVersion": 1,
              "appId": "com.sahl.phone",
              "entries": {
                "prayer_minutes": { "type": "int", "value": "twenty" }
              }
            }
        """.trimIndent()
        assertTrue(PhoneBackup.parseBackup(mismatchedInt) is PhoneBackup.ParseResult.Error)

        val mismatchedBool = """
            {
              "schemaVersion": 1,
              "appId": "com.sahl.phone",
              "entries": {
                "slide_to_answer": { "type": "boolean", "value": 1 }
              }
            }
        """.trimIndent()
        assertTrue(PhoneBackup.parseBackup(mismatchedBool) is PhoneBackup.ParseResult.Error)

        val badStringSet = """
            {
              "schemaVersion": 1,
              "appId": "com.sahl.phone",
              "entries": {
                "tags": { "type": "string_set", "value": ["ok", 42] }
              }
            }
        """.trimIndent()
        assertTrue(PhoneBackup.parseBackup(badStringSet) is PhoneBackup.ParseResult.Error)

        val unknownType = """
            {
              "schemaVersion": 1,
              "appId": "com.sahl.phone",
              "entries": {
                "x": { "type": "byte_array", "value": "abc" }
              }
            }
        """.trimIndent()
        assertTrue(PhoneBackup.parseBackup(unknownType) is PhoneBackup.ParseResult.Error)
    }

    @Test
    fun phoneNumberNormalization_handlesLatinArabicIndicAndFormatting() {
        assertEquals("97455123456", PhoneBackup.normalizePhoneDigits("+974 5512-3456"))
        assertEquals("97455123456", PhoneBackup.normalizePhoneDigits("+٩٧٤ ٥٥١٢ ٣٤٥٦"))
        assertEquals("97455123456", PhoneBackup.normalizePhoneDigits("۰۰۹۷۴۵۵۱۲۳۴۵۶").drop(2))

        assertEquals("55123456", PhoneBackup.normalizePhoneKey("+974 5512 3456"))
        assertEquals("55123456", PhoneBackup.normalizePhoneKey("0097455123456"))
        assertEquals("55123456", PhoneBackup.normalizePhoneKey("5512-3456"))
        assertEquals("55123456", PhoneBackup.normalizePhoneKey("٥٥١٢٣٤٥٦"))
        assertEquals("999", PhoneBackup.normalizePhoneKey("999"))
    }
}
