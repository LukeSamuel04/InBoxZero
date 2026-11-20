package com.example.inboxzero.core.ai

import com.example.inboxzero.core.ai.config.DebouncePolicy
import com.example.inboxzero.data.model.AppCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class AiDebouncePolicyTest {

    private val policy = DebouncePolicy()

    @Test
    fun systemNotification_triggersImmediatelyWithZeroDelay() {
        val delay = policy.computeDebounceMillis(
            messageType = 3,
            appCategory = AppCategory.SERVICE,
            isMentioned = false
        )
        assertEquals(0L, delay)
    }

    @Test
    fun smsOrPrivateMessageWithSuspectedInstantSignal_usesZeroDelayFastTrackToAi() {
        val delay = policy.computeDebounceMillis(
            messageType = 1,
            appCategory = AppCategory.SERVICE,
            isMentioned = false,
            hasInstantSignal = true
        )
        assertEquals(0L, delay)
    }

    @Test
    fun groupChatWithMention_usesFastTrackDelay() {
        val delay = policy.computeDebounceMillis(
            messageType = 2,
            appCategory = AppCategory.CHAT,
            isMentioned = true
        )
        assertEquals(1_500L, delay)
    }

    @Test
    fun privateChat_usesShortDebounce() {
        val delay = policy.computeDebounceMillis(
            messageType = 1,
            appCategory = AppCategory.CHAT,
            isMentioned = false
        )
        assertEquals(2_500L, delay)
    }

    @Test
    fun groupChat_distinguishesWorkGroupFromCasualGroup() {
        val workDelay = policy.computeDebounceMillis(
            messageType = 2,
            appCategory = AppCategory.WORK,
            isMentioned = false
        )
        val casualDelay = policy.computeDebounceMillis(
            messageType = 2,
            appCategory = AppCategory.CHAT,
            isMentioned = false
        )
        assertEquals(4_500L, workDelay)
        assertEquals(9_000L, casualDelay)
    }
}
