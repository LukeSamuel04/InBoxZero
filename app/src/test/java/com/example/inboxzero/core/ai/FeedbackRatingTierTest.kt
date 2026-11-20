package com.example.inboxzero.core.ai

import com.example.inboxzero.data.model.FeedbackRatingTier
import com.example.inboxzero.data.model.UserFeedbackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedbackRatingTierTest {

    @Test
    fun sessionStateMapping_mapsScoresAndAuthFlagToExactMagneticStops() {
        assertEquals(
            FeedbackRatingTier.INSTANT,
            FeedbackRatingTier.fromSessionState(score = 15, isInstantOrExpiredAuth = true)
        )
        assertEquals(
            FeedbackRatingTier.HIGH,
            FeedbackRatingTier.fromSessionState(score = 88, isInstantOrExpiredAuth = false)
        )
        assertEquals(
            FeedbackRatingTier.MEDIUM,
            FeedbackRatingTier.fromSessionState(score = 54, isInstantOrExpiredAuth = false)
        )
        assertEquals(
            FeedbackRatingTier.LOW,
            FeedbackRatingTier.fromSessionState(score = 28, isInstantOrExpiredAuth = false)
        )
        assertEquals(
            FeedbackRatingTier.NOISE,
            FeedbackRatingTier.fromSessionState(score = 12, isInstantOrExpiredAuth = false)
        )
    }

    @Test
    fun levelLookupAndCanonicalScores_areConsistentAcrossAllFiveStops() {
        assertEquals(10, FeedbackRatingTier.fromLevel(0)?.canonicalScore)
        assertEquals(30, FeedbackRatingTier.fromLevel(1)?.canonicalScore)
        assertEquals(55, FeedbackRatingTier.fromLevel(2)?.canonicalScore)
        assertEquals(85, FeedbackRatingTier.fromLevel(3)?.canonicalScore)
        assertEquals(100, FeedbackRatingTier.fromLevel(4)?.canonicalScore)
        assertNull(FeedbackRatingTier.fromLevel(99))

        assertEquals(UserFeedbackState.NONE, UserFeedbackState.fromCode(0))
        assertEquals(UserFeedbackState.ACCURATE, UserFeedbackState.fromCode(1))
        assertEquals(UserFeedbackState.CORRECTED, UserFeedbackState.fromCode(2))
    }
}
