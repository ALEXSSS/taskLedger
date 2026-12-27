package ledger

fun main() = println(renderReplay(replay(Assignment.accounts, Assignment.events)))
