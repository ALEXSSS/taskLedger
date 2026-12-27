package ledger

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MoneyTest {

    @Test
    fun `AED keeps two decimals and BHD keeps three`() {
        assertEquals(120_000, aed("1200.00").minor)
        assertEquals(10_000, bhd("10.000").minor)
        assertEquals("1,200.00", aed("1200").format())
        assertEquals("10.000", bhd("10").format())
        assertEquals("-0.05", aed("-0.05").format())
        assertEquals("AED -370.00", aed("-370.00").toString())
        assertEquals("BHD 0.004", Money(4, Currency.BHD).toString())
    }

    @Test
    fun `an amount with more decimals than its currency holds is refused, not rounded`() {
        assertFailsWith<IllegalArgumentException> { aed("10.005") }
        assertFailsWith<IllegalArgumentException> { bhd("3.3333") }
        assertFailsWith<IllegalArgumentException> { aed("1,5") }
    }

    @Test
    fun `arithmetic is exact and never mixes currencies`() {
        assertEquals(aed("250.00"), aed("1200.00") - aed("950.00"))
        assertEquals(aed("-370.00"), aed("250.00") + -aed("620.00"))
        assertTrue(aed("-0.01").isNegative)
        assertTrue(aed("0.00").isZero)
        assertTrue(aed("0.01") > aed("0.00"))
        assertFailsWith<ArithmeticException> { Money(Long.MAX_VALUE, Currency.AED) + aed("0.01") }
        assertFailsWith<IllegalArgumentException> { aed("1.00") + bhd("1.000") }
        assertFailsWith<IllegalArgumentException> { aed("1.00") < bhd("1.000") }
    }

    @Test
    fun `an uneven split still adds up to the original amount`() {
        assertEquals(listOf(bhd("3.333"), bhd("3.333"), bhd("3.334")), bhd("10.000").split(3))
        assertEquals(listOf(bhd("3.333"), bhd("3.334"), bhd("3.334")), bhd("10.001").split(3))
    }

    @Test
    fun `the parts of a split add up to the amount and differ by at most one fils`() {
        for (minor in 0L..200L) {
            for (count in 1..7) {
                val amount = Money(minor, Currency.BHD)
                val parts = amount.split(count)
                assertEquals(amount, parts.total(Currency.BHD), "$minor fils in $count parts")
                assertTrue(parts.maxOf { it.minor } - parts.minOf { it.minor } <= 1, "parts differ by at most one fils")
            }
        }
    }
}
