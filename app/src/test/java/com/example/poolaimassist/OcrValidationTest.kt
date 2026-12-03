package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OcrValidationTest {

    @Test
    fun `D1 accepts all valid pool numbers 1 through 15`() {
        for (n in 1..15) {
            val type = when {
                n == 8 -> BallType.EIGHT
                n <= 7 -> BallType.SOLID
                else -> BallType.STRIPE
            }
            val result = OcrResultValidator.validate(listOf(OcrCandidateText("$n", 0.88f)), type)
            assertEquals(n, result.number)
            assertEquals(n.toString(), result.label)
        }
    }

    @Test
    fun `D2 unreadable number falls back to question or type placeholder never 8`() {
        val solidRes = OcrResultValidator.validate(emptyList(), BallType.SOLID)
        assertNull(solidRes.number)
        assertEquals("SOLID?", solidRes.label)

        val stripeRes = OcrResultValidator.validate(emptyList(), BallType.STRIPE)
        assertNull(stripeRes.number)
        assertEquals("STRIPE?", stripeRes.label)

        val unknownRes = OcrResultValidator.validate(emptyList(), BallType.UNKNOWN)
        assertNull(unknownRes.number)
        assertEquals("?", unknownRes.label)
    }

    @Test
    fun `D3 rejects false OCR numbers outside 1 to 15 and non-numeric noise`() {
        val invalidInputs = listOf("0", "16", "88", "999", "ABC", "---")
        for (raw in invalidInputs) {
            val res = OcrResultValidator.validate(listOf(OcrCandidateText(raw, 0.95f)), BallType.SOLID)
            assertNull("Input '$raw' should be rejected", res.number)
            assertEquals("SOLID?", res.label)
        }
    }

    @Test
    fun `D4 handles multiple text candidates safely`() {
        // Clear winner with type-consistent candidate (11 is stripe, 1 is solid)
        val clearStripe = OcrResultValidator.validate(
            candidates = listOf(
                OcrCandidateText("11", 0.90f),
                OcrCandidateText("1", 0.72f)
            ),
            ballType = BallType.STRIPE
        )
        assertEquals(11, clearStripe.number)

        // Ambiguous low-confidence tie should refuse to guess
        val ambiguous = OcrResultValidator.validate(
            candidates = listOf(
                OcrCandidateText("3", 0.62f),
                OcrCandidateText("5", 0.61f)
            ),
            ballType = BallType.SOLID
        )
        assertNull(ambiguous.number)
        assertEquals("SOLID?", ambiguous.label)
    }
}
