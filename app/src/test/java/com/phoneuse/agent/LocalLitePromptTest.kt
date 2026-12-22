package com.phoneuse.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLitePromptTest {

    @Test
    fun containsCoreSafetyInstructions() {
        val prompt = LocalLitePrompt.INSTRUCTIONS

        assertTrue(prompt.contains("Respond in Arabic"))
        assertTrue(prompt.contains("independent allowlist"))
        assertTrue(prompt.contains("explicit confirmation"))
        assertTrue(prompt.contains("Never claim success"))
    }

    @Test
    fun doesNotContainUnresolvedVariables() {
        val prompt = LocalLitePrompt.INSTRUCTIONS

        assertFalse(prompt.contains("{screen}"))
        assertFalse(prompt.contains("{control}"))
        assertFalse(prompt.contains("{risk}"))
    }

    @Test
    fun promptIsCompact() {
        val prompt = LocalLitePrompt.INSTRUCTIONS

        assertTrue(prompt.isNotBlank())
        assertTrue(prompt.length < 4000)
    }
}
