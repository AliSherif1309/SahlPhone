package com.sahl.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerReplyPolicyTest {

    @Test
    fun activePrayerWindowShowsBannerAndDefaultReply() {
        val state = SahlPrayerState(
            available = true,
            inPrayerWindow = true,
            currentPrayerName = "Asr",
            nextPrayerName = "Maghrib",
            gentleRemembranceEnabled = true,
            isFriday = false,
        )

        val ar = PrayerReplyPolicy.resolveReplyPrompt(state, isArabic = true)
        assertTrue(ar.shouldShow)
        assertFalse(ar.isJumuah)
        assertEquals("وقت صلاة العصر · الصلاة قائمة", ar.bannerLabel)
        assertEquals(PrayerReplyPolicy.DEFAULT_MESSAGE_AR, ar.replyMessage)
        assertEquals(2, ar.presets.size)
        assertEquals("في الصلاة", ar.presets[0].label)

        val en = PrayerReplyPolicy.resolveReplyPrompt(state, isArabic = false)
        assertTrue(en.shouldShow)
        assertFalse(en.isJumuah)
        assertEquals("Asr Prayer · Prayer Window Active", en.bannerLabel)
        assertEquals(PrayerReplyPolicy.DEFAULT_MESSAGE_EN, en.replyMessage)
    }

    @Test
    fun outsidePrayerWindowAndUnavailableAreHidden() {
        val outside = SahlPrayerState(
            available = true,
            inPrayerWindow = false,
            currentPrayerName = "Asr",
            isFriday = false,
        )
        assertFalse(PrayerReplyPolicy.resolveReplyPrompt(outside, isArabic = false).shouldShow)
        assertFalse(PrayerReplyPolicy.resolveReplyPrompt(SahlPrayerState.UNAVAILABLE, isArabic = true).shouldShow)
    }

    @Test
    fun fridayDhuhrAutoSelectsJumuahMessageAndPreset() {
        val fridayDhuhrEn = SahlPrayerState(
            available = true,
            inPrayerWindow = true,
            currentPrayerName = "Dhuhr",
            isFriday = true,
        )
        val en = PrayerReplyPolicy.resolveReplyPrompt(fridayDhuhrEn, isArabic = false)
        assertTrue(en.shouldShow)
        assertTrue(en.isJumuah)
        assertEquals("Jumu'ah Prayer · Prayer Window Active", en.bannerLabel)
        assertEquals(PrayerReplyPolicy.PRESET_JUMUAH.messageEn, en.replyMessage)
        assertEquals(3, en.presets.size)
        assertEquals("At Jumu'ah", en.presets[0].label)

        val fridayDhuhrAr = fridayDhuhrEn.copy(currentPrayerName = "الظهر")
        val ar = PrayerReplyPolicy.resolveReplyPrompt(fridayDhuhrAr, isArabic = true)
        assertTrue(ar.shouldShow)
        assertTrue(ar.isJumuah)
        assertEquals("وقت صلاة الجمعة · الصلاة قائمة", ar.bannerLabel)
        assertEquals(PrayerReplyPolicy.PRESET_JUMUAH.messageAr, ar.replyMessage)
        assertEquals("في صلاة الجمعة", ar.presets[0].label)
    }

    @Test
    fun fridayNonDhuhrDoesNotSelectJumuahMessage() {
        val fridayAsr = SahlPrayerState(
            available = true,
            inPrayerWindow = true,
            currentPrayerName = "Asr",
            isFriday = true,
        )
        val prompt = PrayerReplyPolicy.resolveReplyPrompt(fridayAsr, isArabic = false)
        assertTrue(prompt.shouldShow)
        assertFalse(prompt.isJumuah)
        assertEquals(PrayerReplyPolicy.DEFAULT_MESSAGE_EN, prompt.replyMessage)
        assertEquals(3, prompt.presets.size)
    }

    @Test
    fun disabledToggleHidesPromptEvenInPrayerWindow() {
        val state = SahlPrayerState(
            available = true,
            inPrayerWindow = true,
            currentPrayerName = "Maghrib",
            isFriday = false,
        )
        val prompt = PrayerReplyPolicy.resolveReplyPrompt(
            prayerState = state,
            isArabic = true,
            enabled = false,
        )
        assertFalse(prompt.shouldShow)
    }

    @Test
    fun customMessageOverridesDefaultAndJumuah() {
        val state = SahlPrayerState(
            available = true,
            inPrayerWindow = true,
            currentPrayerName = "Dhuhr",
            isFriday = true,
        )
        val customAr = "في المسجد الآن، سأتصل بك بعد عشر دقائق بإذن الله"
        val promptAr = PrayerReplyPolicy.resolveReplyPrompt(
            prayerState = state,
            isArabic = true,
            customMessage = "  $customAr  ",
        )
        assertTrue(promptAr.shouldShow)
        assertTrue(promptAr.isJumuah)
        assertEquals(customAr, promptAr.replyMessage)

        val customEn = "In prayer right now, will ring you back shortly."
        val promptEn = PrayerReplyPolicy.resolveReplyPrompt(
            prayerState = state,
            isArabic = false,
            customMessage = customEn,
        )
        assertEquals(customEn, promptEn.replyMessage)

        val blankOverride = PrayerReplyPolicy.resolveReplyPrompt(
            prayerState = state,
            isArabic = false,
            customMessage = "   ",
        )
        assertEquals(PrayerReplyPolicy.PRESET_JUMUAH.messageEn, blankOverride.replyMessage)
    }
}
