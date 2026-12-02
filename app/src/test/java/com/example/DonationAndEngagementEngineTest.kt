package com.example

import com.example.data.analytics.AutoPopupType
import com.example.data.analytics.EngagementPromptEngine
import com.example.data.analytics.EngagementTelemetryState
import com.example.data.analytics.PopupTriggerMoment
import com.example.data.donation.DonationConfig
import com.example.data.donation.DonationTier
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DonationAndEngagementEngineTest {

    private val dayMs = 24L * 60L * 60L * 1000L
    private val nowMs = 1_750_000_000_000L

    @Test
    fun payPalAndKofiUrlBuildersFormatCorrectly() {
        assertEquals(
            "https://paypal.me/${DonationConfig.PAYPAL_USERNAME}/5USD",
            DonationConfig.buildPayPalUrl("5")
        )
        assertEquals(
            "https://paypal.me/${DonationConfig.PAYPAL_USERNAME}/7.50USD",
            DonationConfig.buildPayPalUrl("$7.5")
        )
        assertEquals(
            "https://paypal.me/${DonationConfig.PAYPAL_USERNAME}",
            DonationConfig.buildPayPalUrl(null)
        )
        assertEquals(
            "https://paypal.me/${DonationConfig.PAYPAL_USERNAME}",
            DonationConfig.buildPayPalUrl("0")
        )
        assertEquals(
            "https://ko-fi.com/${DonationConfig.KOFI_USERNAME}",
            DonationConfig.buildKofiUrl()
        )
        assertEquals(4, DonationTier.entries.size)
    }

    @Test
    fun zxingQrEncoderProducesValidMatrixForPayPalUrl() {
        val url = DonationConfig.buildPayPalUrl("5")
        val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 256, 256)
        assertNotNull(matrix)
        assertEquals(256, matrix.width)
        assertEquals(256, matrix.height)
    }

    @Test
    fun homeDonationBannerRespectsSatisfactionAndCooldownGuardrails() {
        val freshUser = EngagementTelemetryState(
            firstInstallTimestampMs = nowMs - (5 * dayMs),
            sessionCount = 12,
            decksForged = 8,
            studySessionsCompleted = 8
        )
        assertFalse(
            "User installed <14 days must not see home banner",
            EngagementPromptEngine.shouldShowHomeDonationBanner(freshUser, nowMs)
        )
        assertFalse(
            "User installed <14 days must not see post-op support card",
            EngagementPromptEngine.shouldShowPostOperationSupportCard(freshUser, nowMs)
        )

        val lowUsageUser = freshUser.copy(
            firstInstallTimestampMs = nowMs - (20 * dayMs),
            sessionCount = 6,
            decksForged = 4,
            studySessionsCompleted = 4
        )
        assertFalse(
            "User with <15 ops or <10 sessions must not see home banner",
            EngagementPromptEngine.shouldShowHomeDonationBanner(lowUsageUser, nowMs)
        )

        val satisfiedUser = freshUser.copy(
            firstInstallTimestampMs = nowMs - (20 * dayMs),
            sessionCount = 10,
            decksForged = 8,
            studySessionsCompleted = 7
        )
        assertTrue(
            "Satisfied user (15+ ops, 10+ sessions, 14+ days) should see home banner",
            EngagementPromptEngine.shouldShowHomeDonationBanner(satisfiedUser, nowMs)
        )
        assertTrue(
            "Satisfied user (10+ ops, 14+ days) may see post-op support card",
            EngagementPromptEngine.shouldShowPostOperationSupportCard(satisfiedUser, nowMs)
        )

        val dismissedRecently = satisfiedUser.copy(
            lastDonationBannerDismissedMs = nowMs - (20 * dayMs)
        )
        assertFalse(
            "Dismissing banner must silence it for 45 days",
            EngagementPromptEngine.shouldShowHomeDonationBanner(dismissedRecently, nowMs)
        )
        assertFalse(
            "Dismissing support card must silence post-op card for 30 days",
            EngagementPromptEngine.shouldShowPostOperationSupportCard(dismissedRecently, nowMs)
        )

        val dismissedLongAgo = satisfiedUser.copy(
            lastDonationBannerDismissedMs = nowMs - (46 * dayMs)
        )
        assertTrue(
            "Banner may return after 45-day cooldown",
            EngagementPromptEngine.shouldShowHomeDonationBanner(dismissedLongAgo, nowMs)
        )

        val supporter = satisfiedUser.copy(isActiveSupporter = true)
        assertFalse(
            "Active Supporter must NEVER see donation banner",
            EngagementPromptEngine.shouldShowHomeDonationBanner(supporter, nowMs)
        )
        assertFalse(
            "Active Supporter must NEVER see post-op support card",
            EngagementPromptEngine.shouldShowPostOperationSupportCard(supporter, nowMs)
        )
    }

    @Test
    fun donationAutoPromptNeverShowsAtAppStartAndEnforcesMinimalGuardrails() {
        val milestoneUser = EngagementTelemetryState(
            firstInstallTimestampMs = nowMs - (20 * dayMs),
            sessionCount = 12,
            distinctActiveDays = 10,
            positiveScore = 50,
            decksForged = 8,
            studySessionsCompleted = 8,
            matchBlitzGamesCompleted = 4, // 20 total core ops -> Milestone 20!
            rateCompleted = true,
            shareOptedOut = true
        )

        // NEVER at app start
        assertNull(
            EngagementPromptEngine.evaluateBestPopup(
                state = milestoneUser,
                moment = PopupTriggerMoment.APP_START,
                sessionAgeMs = 300_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )

        // NEVER within first 3 minutes (180s)
        assertNull(
            EngagementPromptEngine.evaluateBestPopup(
                state = milestoneUser,
                moment = PopupTriggerMoment.STUDY_COMPLETED,
                sessionAgeMs = 120_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )

        // NEVER within 72h of an error
        assertNull(
            EngagementPromptEngine.evaluateBestPopup(
                state = milestoneUser.copy(lastErrorTimestampMs = nowMs - (48L * 60L * 60L * 1000L)),
                moment = PopupTriggerMoment.STUDY_COMPLETED,
                sessionAgeMs = 300_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )

        // NEVER within 21-day global cooldown after any prior popup
        assertNull(
            EngagementPromptEngine.evaluateBestPopup(
                state = milestoneUser.copy(lastAnyPopupShownMs = nowMs - (14 * dayMs)),
                moment = PopupTriggerMoment.STUDY_COMPLETED,
                sessionAgeMs = 300_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )

        // NEVER without an uncelebrated milestone (e.g. 19 core ops < 20)
        assertNull(
            EngagementPromptEngine.evaluateBestPopup(
                state = milestoneUser.copy(matchBlitzGamesCompleted = 3),
                moment = PopupTriggerMoment.STUDY_COMPLETED,
                sessionAgeMs = 300_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )

        // Fires cleanly at Milestone 20 after positive study victory
        val suggestion = EngagementPromptEngine.evaluateBestPopup(
            state = milestoneUser,
            moment = PopupTriggerMoment.STUDY_COMPLETED,
            sessionAgeMs = 300_000L,
            promptShownThisSession = false,
            currentVersionCode = 1,
            nowMs = nowMs
        )
        assertNotNull(suggestion)
        assertEquals(AutoPopupType.DONATE_SUPPORT, suggestion!!.type)
        assertEquals(20, suggestion.milestoneCount)

        // 60-day cooldown respected after showing once
        assertNull(
            EngagementPromptEngine.evaluateBestPopup(
                state = milestoneUser.copy(
                    decksForged = 30,
                    studySessionsCompleted = 20, // 50+ ops -> milestone 50 reached
                    lastCelebratedMilestone = 20,
                    donationPromptCount = 1,
                    lastDonationPromptMs = nowMs - (45 * dayMs),
                    lastAnyPopupShownMs = nowMs - (45 * dayMs)
                ),
                moment = PopupTriggerMoment.STUDY_COMPLETED,
                sessionAgeMs = 300_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )

        // Active Supporter permanently disables auto-prompts
        assertNull(
            EngagementPromptEngine.evaluateBestPopup(
                state = milestoneUser.copy(isActiveSupporter = true),
                moment = PopupTriggerMoment.STUDY_COMPLETED,
                sessionAgeMs = 300_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )
    }

    @Test
    fun rateAndSharePromptsEnforceMinimalInstallAgeAndLifetimeCaps() {
        val earlyUser = EngagementTelemetryState(
            firstInstallTimestampMs = nowMs - (3 * dayMs),
            sessionCount = 12,
            distinctActiveDays = 3,
            positiveScore = 40,
            decksForged = 4,
            studySessionsCompleted = 6
        )
        // Too early (<7 days) -> neither Rate nor Share may appear
        assertNull(
            EngagementPromptEngine.evaluateBestPopup(
                state = earlyUser,
                moment = PopupTriggerMoment.DECK_FORGED,
                sessionAgeMs = 300_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )

        // Share prompt capped at max 1 lifetime prompt
        val retainedUser = EngagementTelemetryState(
            firstInstallTimestampMs = nowMs - (30 * dayMs),
            sessionCount = 12,
            distinctActiveDays = 10,
            positiveScore = 45,
            decksForged = 4,
            studySessionsCompleted = 6,
            rateCompleted = true,
            sharePromptCount = 1,
            lastSharePromptMs = nowMs - (90 * dayMs)
        )
        assertNull(
            "Share prompt must never fire more than once in lifetime",
            EngagementPromptEngine.evaluateBestPopup(
                state = retainedUser,
                moment = PopupTriggerMoment.STUDY_COMPLETED,
                sessionAgeMs = 300_000L,
                promptShownThisSession = false,
                currentVersionCode = 1,
                nowMs = nowMs
            )
        )
    }
}
