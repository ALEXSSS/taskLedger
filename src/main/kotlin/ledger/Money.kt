package ledger

import java.math.BigDecimal
import java.util.Locale

enum class Currency(val decimals: Int) { AED(2), BHD(3) }

/** A whole number of fils, the smallest unit of both currencies, so an amount never has extra decimals. */
data class Money(val minor: Long, val currency: Currency) : Comparable<Money> {

    val isZero: Boolean get() = minor == 0L
    val isNegative: Boolean get() = minor < 0
    val isPositive: Boolean get() = minor > 0

    operator fun plus(other: Money): Money =
        Money(Math.addExact(minor, requireSameCurrency(other).minor), currency)

    operator fun minus(other: Money): Money =
        Money(Math.subtractExact(minor, requireSameCurrency(other).minor), currency)

    operator fun unaryMinus(): Money = Money(Math.negateExact(minor), currency)

    override fun compareTo(other: Money): Int = minor.compareTo(requireSameCurrency(other).minor)

    private fun requireSameCurrency(other: Money): Money {
        require(other.currency == currency) { "cannot combine $currency with ${other.currency}" }
        return other
    }

    /** Adds up to exactly this amount; the fils left over go to the last parts: 3.333, 3.333, 3.334. */
    fun split(parts: Int): List<Money> {
        require(parts >= 1 && minor >= 0) { "cannot split $this into $parts parts" }
        val share = minor / parts
        val leftover = minor % parts
        return List(parts) { index -> Money(if (index < parts - leftover) share else share + 1, currency) }
    }

    /** `1,200.00` or `-370.00` */
    fun format(): String = "%,.${currency.decimals}f".format(Locale.ROOT, BigDecimal.valueOf(minor, currency.decimals))

    /** `+25.00` or `-25.00` */
    fun signed(): String = (if (isPositive) "+" else "") + format()

    override fun toString(): String = "$currency ${format()}"

    companion object {
        fun zero(currency: Currency): Money = Money(0, currency)

        /** Reads `1200.00` or `950`. Too many decimals are refused, not rounded. */
        fun of(text: String, currency: Currency): Money {
            val amount = BigDecimal(text)
            require(amount.scale() <= currency.decimals) { "$currency has ${currency.decimals} decimals, not '$text'" }
            return Money(amount.movePointRight(currency.decimals).longValueExact(), currency)
        }
    }
}

fun aed(text: String): Money = Money.of(text, Currency.AED)

fun bhd(text: String): Money = Money.of(text, Currency.BHD)

fun Iterable<Money>.total(currency: Currency): Money = fold(Money.zero(currency)) { sum, amount -> sum + amount }
