package com.sahl.phone

import android.content.Context
import android.os.Build
import android.telecom.TelecomManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import java.util.Locale

data class SimSubscription(
    val slotIndex: Int,
    val subscriptionId: Int,
    val iccId: String? = null,
    val active: Boolean = true
)

/**
 * Maps SIM 1 (slot 0) and SIM 2 (slot 1) to all known Telephony/Telecom identifiers
 * (subscriptionId, normalized ICCID with/without trailing 'F' and >=15-char prefix,
 * and PhoneAccountHandle.id) and matches CallLog rows against them.
 */
class SimMatcher(
    subscriptions: List<SimSubscription>,
    phoneAccountIds: List<String> = emptyList()
) {
    private class SlotTokens {
        val exact = LinkedHashSet<String>()
        val prefixes = LinkedHashSet<String>()
    }

    private val slotTokens = LinkedHashMap<Int, SlotTokens>()
    private val activeSubIds = HashSet<String>()

    init {
        val validSubs = subscriptions.filter { it.slotIndex >= 0 }
        for (sub in validSubs) {
            val tokens = slotTokens.getOrPut(sub.slotIndex) { SlotTokens() }
            val subIdStr = sub.subscriptionId.toString()
            tokens.exact.add(subIdStr)
            if (sub.active) activeSubIds.add(subIdStr)
            addIccTokens(tokens, sub.iccId)
        }

        val normalizedAccounts = phoneAccountIds.mapIndexedNotNull { index, raw ->
            normalize(raw)?.let { index to it }
        }
        val matchedAccountIndices = HashSet<Int>()
        val slotsWithAccount = HashSet<Int>()

        // Pass 1: match PhoneAccountHandle.id to a SubscriptionInfo by subId or iccId
        for ((idx, accNorm) in normalizedAccounts) {
            val matchedSlot = findMatchingSlot(accNorm)
            if (matchedSlot != null) {
                addAccountToken(slotTokens.getOrPut(matchedSlot) { SlotTokens() }, accNorm)
                matchedAccountIndices.add(idx)
                slotsWithAccount.add(matchedSlot)
            }
        }

        // Pass 2: match remaining PhoneAccountHandle.ids by index (or sole remaining slot)
        val knownSlots = validSubs.map { it.slotIndex }.toSet()
        val unmatchedAccounts = normalizedAccounts.filter { it.first !in matchedAccountIndices }
        for ((idx, accNorm) in unmatchedAccounts) {
            val targetSlot = when {
                idx in 0..1 && idx !in slotsWithAccount && (knownSlots.isEmpty() || idx in knownSlots) -> idx
                else -> null
            }
            if (targetSlot != null) {
                addAccountToken(slotTokens.getOrPut(targetSlot) { SlotTokens() }, accNorm)
                matchedAccountIndices.add(idx)
                slotsWithAccount.add(targetSlot)
            }
        }

        val stillUnmatched = normalizedAccounts.filter { it.first !in matchedAccountIndices }
        val openSlots = knownSlots.filter { it in 0..1 && it !in slotsWithAccount }.sorted()
        if (stillUnmatched.size == 1 && openSlots.size == 1) {
            addAccountToken(slotTokens.getOrPut(openSlots[0]) { SlotTokens() }, stillUnmatched[0].second)
        }
    }

    fun hasDualSim(): Boolean = slotTokens.keys.count { it == 0 || it == 1 } >= 2

    fun matchesSlot(slotIndex: Int, phoneAccountId: String?, extraSubIds: List<String> = emptyList()): Boolean {
        val tokens = slotTokens[slotIndex]

        if (tokens != null) {
            val primaryNorm = normalize(phoneAccountId)
            if (primaryNorm != null && tokenMatches(tokens, primaryNorm)) return true
            for (extra in extraSubIds) {
                val extraNorm = normalize(extra) ?: continue
                if (tokenMatches(tokens, extraNorm)) return true
            }
        }

        // Safe "0" / "1" slot-index fallback ONLY when PHONE_ACCOUNT_ID is literally "0" or "1"
        // and does not conflict with an active subscriptionId or another slot's known token.
        val trimmedPrimary = phoneAccountId?.trim()
        if ((slotIndex == 0 && trimmedPrimary == "0") || (slotIndex == 1 && trimmedPrimary == "1")) {
            if (trimmedPrimary !in activeSubIds && !matchesAnyOtherSlot(slotIndex, trimmedPrimary)) {
                return true
            }
        }

        return false
    }

    private fun findMatchingSlot(accNorm: String): Int? {
        for ((slot, tokens) in slotTokens) {
            if (tokenMatches(tokens, accNorm)) return slot
        }
        return null
    }

    private fun matchesAnyOtherSlot(slotIndex: Int, normToken: String): Boolean {
        for ((slot, tokens) in slotTokens) {
            if (slot != slotIndex && tokenMatches(tokens, normToken)) return true
        }
        return false
    }

    private fun addIccTokens(tokens: SlotTokens, rawIccId: String?) {
        val norm = normalize(rawIccId) ?: return
        tokens.exact.add(norm)
        val stripped = stripTrailingF(norm)
        tokens.exact.add(stripped)
        if (norm.length >= MIN_PREFIX_LEN) tokens.prefixes.add(norm)
        if (stripped.length >= MIN_PREFIX_LEN) tokens.prefixes.add(stripped)
    }

    private fun addAccountToken(tokens: SlotTokens, accNorm: String) {
        tokens.exact.add(accNorm)
        val stripped = stripTrailingF(accNorm)
        tokens.exact.add(stripped)
        if (accNorm.length >= MIN_PREFIX_LEN) tokens.prefixes.add(accNorm)
        if (stripped.length >= MIN_PREFIX_LEN) tokens.prefixes.add(stripped)
    }

    private fun tokenMatches(tokens: SlotTokens, normCandidate: String): Boolean {
        if (normCandidate in tokens.exact) return true
        val stripped = stripTrailingF(normCandidate)
        if (stripped in tokens.exact) return true
        if (stripped.length >= MIN_PREFIX_LEN) {
            for (prefix in tokens.prefixes) {
                if (prefix.startsWith(stripped) || stripped.startsWith(prefix)) return true
            }
        }
        return false
    }

    companion object {
        private const val MIN_PREFIX_LEN = 15

        internal fun normalize(raw: String?): String? {
            val s = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
            return s.ifEmpty { null }
        }

        internal fun stripTrailingF(normalized: String): String {
            val stripped = normalized.trimEnd('F')
            return stripped.ifEmpty { normalized }
        }

        @Suppress("MissingPermission")
        fun fromContext(context: Context): SimMatcher {
            val subs = ArrayList<SimSubscription>()
            val seen = HashSet<String>()

            fun addInfos(infos: List<SubscriptionInfo>?, active: Boolean) {
                if (infos == null) return
                for (info in infos) {
                    val slot = info.simSlotIndex
                    if (slot < 0) continue
                    val icc = try { info.iccId } catch (_: Exception) { null }
                    val key = "$slot:${info.subscriptionId}:${icc ?: ""}:$active"
                    if (seen.add(key)) {
                        subs.add(SimSubscription(slot, info.subscriptionId, icc, active))
                    }
                }
            }

            try {
                val sm = context.getSystemService(SubscriptionManager::class.java)
                if (sm != null) {
                    addInfos(try { sm.activeSubscriptionInfoList } catch (_: Exception) { null }, active = true)
                    if (Build.VERSION.SDK_INT >= 28) {
                        addInfos(try { sm.accessibleSubscriptionInfoList } catch (_: Exception) { null }, active = false)
                    }
                    // Also try allSubscriptionInfoList if accessible on OEM builds
                    val allInfos = try {
                        @Suppress("UNCHECKED_CAST")
                        sm.javaClass.getMethod("getAllSubscriptionInfoList").invoke(sm) as? List<SubscriptionInfo>
                    } catch (_: Exception) {
                        null
                    }
                    addInfos(allInfos, active = false)
                }
            } catch (_: Exception) {
            }

            val accountIds = try {
                context.getSystemService(TelecomManager::class.java)
                    ?.callCapablePhoneAccounts
                    ?.mapNotNull { it.id }
                    ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }

            return SimMatcher(subs, accountIds)
        }
    }
}
