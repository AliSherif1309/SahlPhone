package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditUpgradesTest {

    @Test
    fun t9_mapsLatinArabicAndMixedNames() {
        // Latin
        assertEquals("24633", Data.t9("Ahmed"))
        assertEquals("7245", Data.t9("Sahl"))

        // Arabic (normalized via Norm.text: أ/إ/آ -> ا, ة -> ه, ى -> ي)
        assertEquals("2384", Data.t9("أحمد"))
        assertEquals("2384", Data.t9("احمد"))
        assertEquals("8384", Data.t9("محمد"))
        assertEquals("72688", Data.t9("فاطمة"))
        assertEquals("8959", Data.t9("موسى"))

        // Mixed with space preserved
        assertEquals("254 2384", Data.t9("Ali أحمد"))
    }

    @Test
    fun callNotesEngine_replaceAllSimulatesRestoreCacheInvalidation() {
        val engine = CallNotesEngine()
        val ts = 1_700_000_000_000L
        assertTrue(engine.upsert(number = "+97455112233", callTimestamp = ts, text = "Stale RAM note"))

        // Simulated restore clears/replaces in-memory cache with restored entries
        val restored = listOf(
            CallNoteEntry(
                callLogId = 77L,
                normalizedNumber = Norm.phoneKey("+97455112233"),
                callTimestamp = ts,
                text = "Restored backup note"
            )
        )
        engine.replaceAll(restored)

        val (found, _) = engine.findForCall(number = "55112233", callTimestamp = ts, callLogId = 77L)
        assertNotNull(found)
        assertEquals("Restored backup note", found?.text)

        // Clearing completely removes stale entries
        engine.replaceAll(emptyList())
        val (afterClear, _) = engine.findForCall(number = "55112233", callTimestamp = ts, callLogId = 77L)
        assertNull(afterClear)
    }

    @Test
    fun callLogSql_chunkIdsAndSuffixSelection() {
        assertTrue(CallLogSql.chunkIds(emptyList()).isEmpty())
        assertEquals(listOf(listOf(1L, 2L, 3L)), CallLogSql.chunkIds(listOf(1L, 2L, 3L), chunkSize = 500))

        val ids = (1L..1201L).toList()
        val chunks = CallLogSql.chunkIds(ids, chunkSize = 500)
        assertEquals(3, chunks.size)
        assertEquals(500, chunks[0].size)
        assertEquals(500, chunks[1].size)
        assertEquals(201, chunks[2].size)
        assertEquals(ids, chunks.flatten())

        val (sel, args) = CallLogSql.suffixSelection("number", "+974 5555 1234")
        assertEquals("number LIKE ?", sel)
        assertEquals(listOf("%55551234"), args?.toList())

        val (tooShortSel, tooShortArgs) = CallLogSql.suffixSelection("number", "12")
        assertNull(tooShortSel)
        assertNull(tooShortArgs)
    }
}
