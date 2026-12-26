package ledger

/** Replays the event stream of the brief and prints the day-by-day report. */
fun main() {
    val ledger = replay(Assignment.accounts, Assignment.events)
    println(renderReplay(ledger))
}
