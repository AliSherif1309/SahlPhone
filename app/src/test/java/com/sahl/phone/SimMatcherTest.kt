package com.sahl.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimMatcherTest {

    @Test
    fun matchesBySubscriptionId() {
        val matcher = SimMatcher(
            subscriptions = listOf(
                SimSubscription(slotIndex = 0, subscriptionId = 1, iccId = "8997401111111111111F"),
                SimSubscription(slotIndex = 1, subscriptionId = 2, iccId = "8997402222222222222F")
            ),
            phoneAccountIds = listOf("8997401111111111111F", "8997402222222222222F")
        )

        assertTrue(matcher.hasDualSim())
        assertTrue(matcher.matchesSlot(0, "1"))
        assertFalse(matcher.matchesSlot(1, "1"))
        assertTrue(matcher.matchesSlot(1, "2"))
        assertFalse(matcher.matchesSlot(0, "2"))
    }

    @Test
    fun matchesByIccIdWithAndWithoutTrailingFAndTruncatedPrefix() {
        val matcher = SimMatcher(
            subscriptions = listOf(
                SimSubscription(slotIndex = 0, subscriptionId = 3, iccId = " 8997401234567890123f "),
                SimSubscription(slotIndex = 1, subscriptionId = 4, iccId = "8997409876543210987")
            )
        )

        // Exact & case-insensitive & whitespace
        assertTrue(matcher.matchesSlot(0, "8997401234567890123F"))
        assertTrue(matcher.matchesSlot(0, " 8997401234567890123f "))
        // Trailing F stripped in call log
        assertTrue(matcher.matchesSlot(0, "8997401234567890123"))
        // Trailing F added in call log for SIM 2
        assertTrue(matcher.matchesSlot(1, "8997409876543210987F"))
        // Truncated 15-char prefix match
        assertTrue(matcher.matchesSlot(0, "899740123456789"))
        assertTrue(matcher.matchesSlot(1, "899740987654321"))
        // Too short (< 15 chars) must NOT prefix-match
        assertFalse(matcher.matchesSlot(0, "89974012345678"))
        // Different ICCID must NOT cross-match
        assertFalse(matcher.matchesSlot(1, "8997401234567890123"))
        assertFalse(matcher.matchesSlot(0, "8997409876543210987"))
    }

    @Test
    fun matchesByPhoneAccountHandleIdViaIccIdAndIndexFallback() {
        // Reversed Telecom PhoneAccountHandle order matched by ICCID
        val reversed = SimMatcher(
            subscriptions = listOf(
                SimSubscription(slotIndex = 0, subscriptionId = 10, iccId = "8997401111111111111F"),
                SimSubscription(slotIndex = 1, subscriptionId = 11, iccId = "8997402222222222222F")
            ),
            phoneAccountIds = listOf("8997402222222222222", "8997401111111111111")
        )
        assertTrue(reversed.matchesSlot(0, "8997401111111111111"))
        assertFalse(reversed.matchesSlot(1, "8997401111111111111"))
        assertTrue(reversed.matchesSlot(1, "8997402222222222222"))
        assertFalse(reversed.matchesSlot(0, "8997402222222222222"))

        // Opaque OEM/eSIM PhoneAccountHandle IDs matched via index fallback
        val opaque = SimMatcher(
            subscriptions = listOf(
                SimSubscription(slotIndex = 0, subscriptionId = 5, iccId = null),
                SimSubscription(slotIndex = 1, subscriptionId = 6, iccId = null)
            ),
            phoneAccountIds = listOf("honor_sim_handle_a", "honor_esim_handle_b")
        )
        assertTrue(opaque.matchesSlot(0, "honor_sim_handle_a"))
        assertFalse(opaque.matchesSlot(1, "honor_sim_handle_a"))
        assertTrue(opaque.matchesSlot(1, "HONOR_ESIM_HANDLE_B"))
        assertFalse(opaque.matchesSlot(0, "honor_esim_handle_b"))
    }

    @Test
    fun matchesViaOemSubIdColumnsWhenPhoneAccountIdIsMissingOrUnrelated() {
        val matcher = SimMatcher(
            subscriptions = listOf(
                SimSubscription(slotIndex = 0, subscriptionId = 7, iccId = "8997401111111111111"),
                SimSubscription(slotIndex = 1, subscriptionId = 8, iccId = "8997402222222222222")
            ),
            phoneAccountIds = listOf("pa_sim1", "pa_sim2")
        )

        // Missing PHONE_ACCOUNT_ID, OEM sub_id has subscriptionId
        assertTrue(matcher.matchesSlot(0, null, listOf("7")))
        assertFalse(matcher.matchesSlot(1, null, listOf("7")))
        assertTrue(matcher.matchesSlot(1, "", listOf("8")))
        // Unrelated PHONE_ACCOUNT_ID, OEM column has ICCID
        assertTrue(matcher.matchesSlot(1, "unknown_handle", listOf("8997402222222222222F")))
        assertFalse(matcher.matchesSlot(0, "unknown_handle", listOf("8997402222222222222F")))
    }

    @Test
    fun safeSlotIndexFallbackRespectsActiveSubscriptionIdConflicts() {
        // Active subIds are 2 and 3 -> "0" and "1" do not conflict, so safe fallback applies
        val nonConflicting = SimMatcher(
            subscriptions = listOf(
                SimSubscription(slotIndex = 0, subscriptionId = 2),
                SimSubscription(slotIndex = 1, subscriptionId = 3)
            )
        )
        assertTrue(nonConflicting.matchesSlot(0, "0"))
        assertFalse(nonConflicting.matchesSlot(1, "0"))
        assertTrue(nonConflicting.matchesSlot(1, "1"))
        assertFalse(nonConflicting.matchesSlot(0, "1"))

        // Active subIds are 1 (SIM 1) and 2 (SIM 2) -> "1" MUST match SIM 1, NOT SIM 2
        val conflicting = SimMatcher(
            subscriptions = listOf(
                SimSubscription(slotIndex = 0, subscriptionId = 1),
                SimSubscription(slotIndex = 1, subscriptionId = 2)
            )
        )
        assertTrue(conflicting.matchesSlot(0, "1"))
        assertFalse(conflicting.matchesSlot(1, "1"))
        assertTrue(conflicting.matchesSlot(0, "0"))
        assertFalse(conflicting.matchesSlot(1, "0"))
    }

    @Test
    fun rejectsNonMatchingAndEmptyIds() {
        val matcher = SimMatcher(
            subscriptions = listOf(
                SimSubscription(slotIndex = 0, subscriptionId = 1, iccId = "8997401111111111111"),
                SimSubscription(slotIndex = 1, subscriptionId = 2, iccId = "8997402222222222222")
            ),
            phoneAccountIds = listOf("pa_1", "pa_2")
        )

        assertFalse(matcher.matchesSlot(0, null))
        assertFalse(matcher.matchesSlot(1, null))
        assertFalse(matcher.matchesSlot(0, ""))
        assertFalse(matcher.matchesSlot(1, "   "))
        assertFalse(matcher.matchesSlot(0, "voip_account_99"))
        assertFalse(matcher.matchesSlot(1, "voip_account_99", listOf("999")))
    }
}
