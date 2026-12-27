package ledger

import java.util.Locale

/**
 * Not a test. Prints the table of timings in task2/ARCHITECTURE.md, section 1; takes about a minute:
 * `./mvnw -q test-compile exec:java@scale`
 */
fun main() {
    println("The brief's stream a hundred times over, on a hundred pairs of accounts:")
    println("  " + hundredCopiesOfTheBrief())
    println()
    println("One credit, one authorization and one settlement per account per day.")
    println("  accounts  days  events  one authorization  all intake  all closes  the last close  its report")
    run(400, days = 6)   // not shown: the first run is slower than the rest
    println("  More accounts, six days:")
    for (accounts in listOf(400, 800, 1600)) println("  " + run(accounts, days = 6))
    println("  More history, forty accounts:")
    for (days in listOf(60, 120, 240)) println("  " + run(40, days))
}

private fun run(accounts: Int, days: Int): String {
    val all = (1..accounts).map { Account("A%04d".format(it), Currency.AED) }
    val ledger = Ledger(all)
    var intake = 0L
    var closes = 0L
    var lastClose = 0L
    var lastDayAuthorizations = 0L
    for (day in 1..days) {
        val start = System.nanoTime()
        for (account in all) {
            ledger.submit(Credit("C-$day-${account.id}", day, account.id, aed("100.00"), day))
            val asked = System.nanoTime()
            ledger.submit(Authorization("A-$day-${account.id}", day, account.id, "Auth-$day-${account.id}", aed("50.00"), day))
            if (day == days) lastDayAuthorizations += System.nanoTime() - asked
            ledger.submit(Settlement("S-$day-${account.id}", day, account.id, "Auth-$day-${account.id}", aed("40.00"), day))
        }
        val taken = System.nanoTime()
        ledger.closeDay()
        lastClose = System.nanoTime() - taken
        intake += taken - start
        closes += lastClose
    }
    check(ledger.events.none { it.outcome == Outcome.REJECTED }) { "the probe's own events must all be accepted" }
    val asked = System.nanoTime()
    ledger.report(days)
    val report = System.nanoTime() - asked
    return "%8d  %4d  %6d  %17s  %10s  %10s  %14s  %10s".format(
        Locale.ROOT, accounts, days, ledger.events.size, "%.2f ms".format(Locale.ROOT, lastDayAuthorizations / 1e6 / accounts),
        seconds(intake), seconds(closes), "%.0f ms".format(Locale.ROOT, lastClose / 1e6), seconds(report),
    )
}

/** Each copy has its own pair of accounts. */
private fun hundredCopiesOfTheBrief(): String {
    val copies = 1..100
    val accounts = copies.flatMap { listOf(Account("X$it", Currency.AED), Account("Y$it", Currency.BHD)) }
    val events = Assignment.events.flatMap { event ->
        copies.map { copy ->
            val account = (if (event.accountId == Assignment.AED_ACCOUNT) "X" else "Y") + copy
            when (event) {
                is Credit -> event.copy(id = "${event.id}-$copy", accountId = account)
                is Debit -> event.copy(id = "${event.id}-$copy", accountId = account)
                is Authorization -> event.copy(id = "${event.id}-$copy", accountId = account, authId = "${event.authId}-$copy")
                is Settlement -> event.copy(id = "${event.id}-$copy", accountId = account, authId = "${event.authId}-$copy")
                is Reversal -> event.copy(id = "${event.id}-$copy", accountId = account, reversesEventId = "${event.reversesEventId}-$copy")
            }
        }
    }
    val start = System.nanoTime()
    val ledger = replay(accounts, events)
    val took = System.nanoTime() - start
    check(ledger.closingBalance("X1", 6) == aed("466.02")) { "every copy must end where the brief's stream ends" }
    return "${ledger.events.size} events, ${ledger.entries.size} postings, replayed in ${seconds(took)}"
}

private fun seconds(nanos: Long): String = "%.2f s".format(Locale.ROOT, nanos / 1e9)
