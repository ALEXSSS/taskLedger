package ledger

import java.util.Locale

/**
 * The timings quoted in task2/ARCHITECTURE.md, section 1. Not a test: it asserts nothing about
 * speed and `./mvnw test` does not run it. Run it with
 *
 *     ./mvnw -q test-compile exec:java@scale
 *
 * Every row is one run on a fresh ledger, all in the same JVM: wall-clock time, no deliberate
 * warm-up, no repetition. The whole probe takes a minute or two. Read the growth from one row to
 * the next; the absolute figures belong to the machine and the moment.
 */
fun main() {
    println("The brief's stream a hundred times over, on a hundred pairs of accounts:")
    println("  " + hundredCopiesOfTheBrief())
    println()
    println("One credit, one authorization and one settlement per account per day, for six days:")
    println("  accounts  events  one authorization  taking the events in  six end-of-day runs")
    for (accounts in listOf(100, 200, 400)) println("  " + sixDays(accounts, withCards = true))
    println()
    println("The same 400 accounts with the credits only:")
    println("  accounts  events  one authorization  taking the events in  six end-of-day runs")
    println("  " + sixDays(400, withCards = false))
}

/** Feeds [accounts] accounts for six days and times the intake, the closes and the Day 6 authorizations. */
private fun sixDays(accounts: Int, withCards: Boolean): String {
    val all = (1..accounts).map { Account("A%04d".format(it), Currency.AED) }
    val ledger = Ledger(all)
    var intake = 0L
    var closes = 0L
    var lastDayAuthorizations = 0L
    for (day in 1..6) {
        val start = System.nanoTime()
        for (account in all) {
            ledger.submit(Credit("C-$day-${account.id}", day, account.id, aed("100.00"), day))
            if (withCards) {
                val asked = System.nanoTime()
                ledger.submit(Authorization("A-$day-${account.id}", day, account.id, "Auth-$day-${account.id}", aed("50.00"), day))
                if (day == 6) lastDayAuthorizations += System.nanoTime() - asked
                ledger.submit(Settlement("S-$day-${account.id}", day, account.id, "Auth-$day-${account.id}", aed("40.00"), day))
            }
        }
        val taken = System.nanoTime()
        ledger.closeDay()
        intake += taken - start
        closes += System.nanoTime() - taken
    }
    check(ledger.events.none { it.outcome == Outcome.REJECTED }) { "the probe's own events must all be accepted" }
    val oneAuthorization = if (withCards) "%.1f ms".format(Locale.ROOT, lastDayAuthorizations / 1e6 / accounts) else "-"
    return "%8d  %6d  %17s  %20s  %19s".format(Locale.ROOT, accounts, ledger.events.size, oneAuthorization, seconds(intake), seconds(closes))
}

/** A hundred copies of the brief's ten events, each copy on its own pair of accounts, in the brief's order. */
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
