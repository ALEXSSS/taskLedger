package ledger

import java.util.Locale

/** The currencies in scope, each with the number of decimal places its amounts are stored in. */
enum class Currency(val decimals: Int) {
    AED(2),
    BHD(3);

    /** Minor units (fils) per major unit: 100 for AED, 1000 for BHD. */
    val minorPerMajor: Long = (1..decimals).fold(1L) { acc, _ -> acc * 10 }
}

/**
 * An exact amount of money: a whole number of minor units (fils) in one currency.
 *
 * Every stored amount is an integer, so an amount can never carry more precision than its currency
 * allows and there is no floating point anywhere in the ledger. Anything that is not a whole number
 * of fils (interest, an uneven split) is rounded by an explicit rule before it becomes a [Money].
 */
data class Money(val minor: Long, val currency: Currency) : Comparable<Money> {

    val isZero: Boolean get() = minor == 0L
    val isNegative: Boolean get() = minor < 0
    val isPositive: Boolean get() = minor > 0

    operator fun plus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.addExact(minor, other.minor), currency)
    }

    operator fun minus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.subtractExact(minor, other.minor), currency)
    }

    operator fun unaryMinus(): Money = Money(Math.negateExact(minor), currency)

    override fun compareTo(other: Money): Int {
        requireSameCurrency(other)
        return minor.compareTo(other.minor)
    }

    /**
     * Splits this amount into [parts] instalments that differ by at most one minor unit and add up
     * to exactly this amount. The minor units that do not divide evenly go to the last instalments.
     */
    fun split(parts: Int): List<Money> {
        require(parts >= 1) { "an amount is split into at least one part" }
        require(minor >= 0) { "only a non-negative amount can be split" }
        val base = minor / parts
        val leftover = (minor % parts).toInt()
        return List(parts) { index -> Money(base + if (index >= parts - leftover) 1 else 0, currency) }
    }

    /** The plain amount with the currency's own number of decimals, e.g. `1,200.00` or `-370.00`. */
    fun format(): String {
        val absolute = Math.abs(minor)
        val major = String.format(Locale.ROOT, "%,d", absolute / currency.minorPerMajor)
        val fraction = (absolute % currency.minorPerMajor).toString().padStart(currency.decimals, '0')
        return (if (minor < 0) "-" else "") + major + "." + fraction
    }

    override fun toString(): String = "$currency ${format()}"

    private fun requireSameCurrency(other: Money) =
        require(other.currency == currency) { "cannot combine $currency with ${other.currency}" }

    companion object {
        /** Plain digits, or digits grouped in thousands by commas; then an optional decimal part. */
        private val AMOUNT = Regex("""-?(\d+|\d{1,3}(,\d{3})+)(\.\d+)?""")

        fun zero(currency: Currency): Money = Money(0, currency)

        /**
         * Reads `1,200.00`, `950` or `-25.00`. An input with more decimals than the currency holds is
         * refused: the ledger never silently rounds an amount somebody else decided. A comma is taken
         * only as a thousands separator, so `1,5` is refused as well, not read as 15.
         */
        fun of(text: String, currency: Currency): Money {
            val trimmed = text.trim()
            require(AMOUNT.matches(trimmed)) { "not an amount: '$text'" }
            val clean = trimmed.replace(",", "")
            val unsigned = clean.removePrefix("-")
            val whole = unsigned.substringBefore('.')
            val fraction = unsigned.substringAfter('.', "")
            require(fraction.length <= currency.decimals) {
                "'$text' has more than ${currency.decimals} decimal places, which $currency cannot hold"
            }
            val fractionMinor = fraction.padEnd(currency.decimals, '0').ifEmpty { "0" }.toLong()
            val minor = Math.addExact(Math.multiplyExact(whole.toLong(), currency.minorPerMajor), fractionMinor)
            return Money(if (clean.startsWith("-")) -minor else minor, currency)
        }
    }
}

fun aed(text: String): Money = Money.of(text, Currency.AED)

fun bhd(text: String): Money = Money.of(text, Currency.BHD)

/** Adds up amounts of one currency; an empty list is zero of that currency. */
fun Iterable<Money>.total(currency: Currency): Money = fold(Money.zero(currency)) { sum, amount -> sum + amount }

/**
 * [numerator] / [denominator] rounded to the nearest whole number; an exact half goes to the even
 * neighbour (banker's rounding), so rounding has no systematic direction.
 */
fun divideRoundHalfEven(numerator: Long, denominator: Long): Long {
    require(denominator > 0) { "denominator must be positive" }
    val quotient = Math.floorDiv(numerator, denominator)
    val twiceRemainder = Math.multiplyExact(Math.floorMod(numerator, denominator), 2L)
    return when {
        twiceRemainder < denominator -> quotient
        twiceRemainder > denominator -> quotient + 1
        quotient % 2 == 0L -> quotient
        else -> quotient + 1
    }
}
