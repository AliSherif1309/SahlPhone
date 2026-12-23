package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallNotesStoreTest {

    private val baseTs = 1_700_000_000_000L

    @Test
    fun normalizedNumberMatching_handlesCountryCodeAndLocalEquivalence() {
        val engine = CallNotesEngine()
        assertTrue(engine.upsert(number = "+97433663077", callTimestamp = baseTs, text = "Send invoice"))

        val (matchLocal, _) = engine.findForCall(number = "33663077", callTimestamp = baseTs + 5_000L)
        val (matchDoubleZero, _) = engine.findForCall(number = "00974 3366 3077", callTimestamp = baseTs - 10_000L)
        val (matchArabicDigits, _) = engine.findForCall(number = "٣٣٦٦٣٠٧٧", callTimestamp = baseTs)

        assertEquals("Send invoice", matchLocal?.text)
        assertEquals("Send invoice", matchDoubleZero?.text)
        assertEquals("Send invoice", matchArabicDigits?.text)
    }

    @Test
    fun timestampTolerance_matchesWithin120SecondsAndBackfillsCallLogId() {
        val engine = CallNotesEngine()
        // Saved right as call ended before CallLog row was committed (callLogId = null)
        assertTrue(engine.upsert(number = "+97433663077", callTimestamp = baseTs + 45_000L, text = "Confirm Friday"))

        // Boundary inside +120s
        val (insidePlus, _) = engine.findForCall(number = "33663077", callTimestamp = baseTs + 165_000L)
        assertEquals("Confirm Friday", insidePlus?.text)

        // Boundary inside -120s
        val (insideMinus, _) = engine.findForCall(number = "33663077", callTimestamp = baseTs - 75_000L)
        assertEquals("Confirm Friday", insideMinus?.text)

        // Outside ±120s must NOT match
        val (outsidePlus, _) = engine.findForCall(number = "33663077", callTimestamp = baseTs + 165_001L)
        val (outsideMinus, _) = engine.findForCall(number = "33663077", callTimestamp = baseTs - 75_001L)
        assertNull(outsidePlus)
        assertNull(outsideMinus)

        // Match with CallLog ID backfills callLogId onto the note entry
        val (linked, mutated) = engine.findForCall(
            number = "33663077",
            callTimestamp = baseTs + 3_000L,
            callLogId = 42L,
            backfill = true
        )
        assertTrue(mutated)
        assertEquals(42L, linked?.callLogId)
        assertEquals("Confirm Friday", linked?.text)

        // Once linked to ID 42, exact callLogId matches even if timestamp shifts dramatically
        val (exactMatch, mutatedAgain) = engine.findForCall(
            number = "33663077",
            callTimestamp = baseTs + 999_999_000L,
            callLogId = 42L,
            backfill = true
        )
        assertFalse(mutatedAgain)
        assertEquals("Confirm Friday", exactMatch?.text)
    }

    @Test
    fun perCallIsolation_noteOnOneCallNeverAttachesToHistoricalCallsOfSameContact() {
        val engine = CallNotesEngine()
        val callATs = baseTs
        assertTrue(engine.upsert(number = "+97433663077", callTimestamp = callATs, text = "Only on call A", callLogId = 500L))

        val targets = (0 until 200).map { i ->
            CallNoteTarget(
                callLogIds = listOf(500L - i),
                number = if (i % 2 == 0) "+97433663077" else "33663077",
                // Even if timestamps are spaced by 1 hour (or even 10 seconds!), ID isolation holds.
                callTimestamp = callATs - i * 10_000L,
                allowBackfill = true
            )
        }

        val (resolved, mutated) = engine.resolveForTargets(targets, backfill = true)
        assertFalse(mutated)
        assertEquals(1, resolved.size)
        assertEquals("Only on call A", resolved[0]?.text)
        for (i in 1 until 200) {
            assertNull("Historical call index $i should not inherit call A's note", resolved[i])
        }
    }

    @Test
    fun resolveForTargets_assignsUnlinkedPostCallNoteToClosestCallInDescOrder() {
        val engine = CallNotesEngine()
        val callATs = baseTs
        val callBTs = baseTs + 50_000L // Rapid redial 50s later (still inside ±120s window)

        // Note saved right after Call A (only 4s away from A, 46s away from B)
        engine.upsert(number = "+97433663077", callTimestamp = callATs + 4_000L, text = "Note for A")

        // CallDetailActivity renders newest-first: [Call B, Call A]
        val targets = listOf(
            CallNoteTarget(callLogIds = listOf(101L), number = "33663077", callTimestamp = callBTs, allowBackfill = true),
            CallNoteTarget(callLogIds = listOf(100L), number = "+97433663077", callTimestamp = callATs, allowBackfill = true)
        )

        val (resolved, mutated) = engine.resolveForTargets(targets, backfill = true)
        assertTrue(mutated)
        assertNull("Call B must not steal Call A's note", resolved[0])
        assertEquals("Note for A", resolved[1]?.text)
        assertEquals(100L, resolved[1]?.callLogId)

        // Subsequent lookup on Call B stays null because the note is now linked to ID 100
        val (callBAgain, _) = engine.findForCall("33663077", callBTs, callLogId = 101L)
        assertNull(callBAgain)
    }

    @Test
    fun editAndDeleteNote_onlyModifiesTargetCallAndPreservesOtherCalls() {
        val engine = CallNotesEngine()
        engine.upsert(number = "33663077", callTimestamp = baseTs, text = "Call 1 note", callLogId = 1L)
        engine.upsert(number = "+97433663077", callTimestamp = baseTs + 30_000L, text = "Call 2 note", callLogId = 2L)

        // Edit call 1
        assertTrue(engine.upsert(number = "33663077", callTimestamp = baseTs, text = "Call 1 updated", callLogId = 1L))
        assertEquals("Call 1 updated", engine.findForCall("33663077", baseTs, callLogId = 1L).first?.text)
        assertEquals("Call 2 note", engine.findForCall("33663077", baseTs + 30_000L, callLogId = 2L).first?.text)

        // Delete call 1
        assertTrue(engine.upsert(number = "33663077", callTimestamp = baseTs, text = "   ", callLogId = 1L))
        assertNull(engine.findForCall("33663077", baseTs, callLogId = 1L).first)
        assertEquals("Call 2 note", engine.findForCall("33663077", baseTs + 30_000L, callLogId = 2L).first?.text)
    }

    @Test
    fun groupedRecent_matchesNoteByAnyContainedIdWithoutBackfillingMultiCallGroup() {
        val engine = CallNotesEngine()
        engine.upsert(number = "+97433663077", callTimestamp = baseTs + 5_000L, text = "Grouped note", callLogId = 200L)

        val targets = listOf(
            // Grouped row containing call 201 (newest) and 200 (has note)
            CallNoteTarget(callLogIds = listOf(201L, 200L), number = "33663077", callTimestamp = baseTs + 20_000L, allowBackfill = false),
            // Separate historical row for same contact
            CallNoteTarget(callLogIds = listOf(199L), number = "33663077", callTimestamp = baseTs - 86_400_000L, allowBackfill = true)
        )

        val (resolved, mutated) = engine.resolveForTargets(targets, backfill = true)
        assertFalse(mutated)
        assertEquals("Grouped note", resolved[0]?.text)
        assertNull(resolved[1])
    }

    @Test
    fun multiCallGroup_doesNotBackfillUnlinkedNote() {
        val engine = CallNotesEngine()
        engine.upsert(number = "33663077", callTimestamp = baseTs, text = "Pending link")

        val targets = listOf(
            CallNoteTarget(callLogIds = listOf(301L, 300L), number = "+97433663077", callTimestamp = baseTs + 2_000L, allowBackfill = false)
        )

        val (resolved, mutated) = engine.resolveForTargets(targets, backfill = true)
        assertFalse(mutated)
        assertNotNull(resolved[0])
        assertNull(resolved[0]?.callLogId)
    }

    @Test
    fun backfillCallLogId_andLegacyV1MigrationRoundtrip() {
        val legacyJson = """{"33663077@1700000000":"Legacy call note"}"""
        val legacy = CallNotesCodec.decodeLegacyV1(legacyJson)
        val (merged, migrated) = CallNotesCodec.mergeLegacy(emptyList(), legacy)
        assertTrue(migrated)
        assertEquals(1, merged.size)
        assertEquals("33663077", merged[0].normalizedNumber)
        assertEquals(1_700_000_000_000L, merged[0].callTimestamp)
        assertEquals("Legacy call note", merged[0].text)
        assertNull(merged[0].callLogId)

        val engine = CallNotesEngine(merged)
        assertTrue(engine.backfillCallLogId("+97433663077", 1_700_000_005_000L, 777L))

        val encoded = CallNotesCodec.encodeEntries(engine.snapshot())
        val decoded = CallNotesCodec.decodeEntries(encoded)
        assertEquals(1, decoded.size)
        assertEquals(777L, decoded[0].callLogId)
        assertEquals("33663077", decoded[0].normalizedNumber)
        assertEquals(1_700_000_000_000L, decoded[0].callTimestamp)
        assertEquals("Legacy call note", decoded[0].text)
    }

    @Test
    fun postCallUpdate_findsAndUpdatesAlreadyBackfilledNoteWithinWindow() {
        val engine = CallNotesEngine()
        engine.upsert(number = "+97433663077", callTimestamp = baseTs, text = "Draft", callLogId = 88L)

        // PostCallActivity doesn't know callLogId yet, passes null and timestamp 3s later
        val (found, _) = engine.findForCall("33663077", baseTs + 3_000L, callLogId = null)
        assertEquals("Draft", found?.text)
        assertEquals(88L, found?.callLogId)

        assertTrue(engine.upsert(number = "33663077", callTimestamp = baseTs + 3_000L, text = "Final note", callLogId = null))
        assertEquals(1, engine.snapshot().size)
        assertEquals(88L, engine.snapshot()[0].callLogId)
        assertEquals("Final note", engine.snapshot()[0].text)
    }
}
