package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MoneyTest {

    @Test
    fun `AED keeps two decimals and BHD keeps three`() {
        assertEquals(120_000, aed("1,200.00").minor)
        assertEquals(10_000, bhd("10.000").minor)
        assertEquals("1,200.00", aed("1200").format())
        assertEquals("10.000", bhd("10").format())
        assertEquals("AED -370.00", aed("-370.00").toString())
        assertEquals("BHD 0.004", Money(4, Currency.BHD).toString())
    }

    @Test
    fun `an amount with more decimals than its currency holds is refused, not rounded`() {
        assertFailsWith<IllegalArgumentException> { aed("10.005") }
        assertFailsWith<IllegalArgumentException> { bhd("3.3333") }
        assertFailsWith<IllegalArgumentException> { aed("ten") }
    }

    @Test
    fun `a comma is read only as a thousands separator`() {
        assertEquals(aed("1200000.00"), aed("1,200,000.00"))
        assertEquals(aed("-1200.00"), aed("-1,200.00"))
        assertEquals(bhd("3334.000"), bhd("3,334"), "three thousand, not 3.334")
        // Read as "drop the commas", these would silently become 15.00 and 123.40.
        assertFailsWith<IllegalArgumentException> { aed("1,5") }
        assertFailsWith<IllegalArgumentException> { aed("1,2,3.4") }
        assertFailsWith<IllegalArgumentException> { aed("12,00.00") }
        assertFailsWith<IllegalArgumentException> { aed(",200.00") }
        assertFailsWith<IllegalArgumentException> { aed("1000,000.00") }
        assertFailsWith<IllegalArgumentException> { aed("1,0000") }
    }

    @Test
    fun `arithmetic is exact and never mixes currencies`() {
        assertEquals(aed("250.00"), aed("1200.00") - aed("950.00"))
        assertEquals(aed("-370.00"), aed("250.00") + -aed("620.00"))
        assertTrue(aed("-0.01").isNegative)
        assertTrue(aed("0.00").isZero)
        assertTrue(aed("0.01") > aed("0.00"))
        assertFailsWith<IllegalArgumentException> { aed("1.00") + bhd("1.000") }
        assertFailsWith<IllegalArgumentException> { aed("1.00") < bhd("1.000") }
    }

    @Test
    fun `an uneven split still adds up to the original amount`() {
        val parts = bhd("10.000").split(3)
        assertEquals(listOf(bhd("3.333"), bhd("3.333"), bhd("3.334")), parts)
        assertEquals(bhd("10.000"), parts.total(Currency.BHD))
        // Two leftover fils go to the last two instalments.
        assertEquals(listOf(bhd("3.333"), bhd("3.334"), bhd("3.334")), bhd("10.001").split(3))
    }

    @Test
    fun `a split never drifts for any small amount and any number of parts`() {
        for (minor in 0L..200L) {
            for (count in 1..7) {
                val amount = Money(minor, Currency.BHD)
                val parts = amount.split(count)
                assertEquals(amount, parts.total(Currency.BHD), "$minor fils in $count parts")
                assertTrue(parts.maxOf { it.minor } - parts.minOf { it.minor } <= 1, "parts differ by at most one fils")
            }
        }
    }

    @Test
    fun `division rounds to nearest and sends exact halves to the even neighbour`() {
        assertEquals(19, divideRoundHalfEven(186, 10))   // 18.6 -> 19
        assertEquals(18, divideRoundHalfEven(184, 10))   // 18.4 -> 18
        assertEquals(18, divideRoundHalfEven(185, 10))   // 18.5 -> 18 (even)
        assertEquals(20, divideRoundHalfEven(195, 10))   // 19.5 -> 20 (even)
        assertEquals(0, divideRoundHalfEven(5, 10))      // 0.5 -> 0 (even)
        assertEquals(-2, divideRoundHalfEven(-25, 10))   // -2.5 -> -2 (even)
        assertEquals(-4, divideRoundHalfEven(-35, 10))   // -3.5 -> -4 (even)
        assertEquals(-3, divideRoundHalfEven(-26, 10))   // -2.6 -> -3
    }
}
