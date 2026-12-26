package ledger

private const val WIDTH = 100
private const val LABEL = 40
private const val COLUMN = 12
private val RULE = "=".repeat(WIDTH)

/** The whole replay as text: one block per closed day, then a summary of where everything stands. */
fun renderReplay(ledger: Ledger): String =
    (ledger.reports.map { renderDay(it) } + renderSummary(ledger)).joinToString("\n")

/** One end-of-day block: the events of the day, each account, authorization states, errors. */
fun renderDay(report: DayReport): String = buildString {
    appendLine(RULE)
    appendLine("DAY ${report.day} - end of day")
    appendLine(RULE)

    appendLine("Events received")
    if (report.events.isEmpty()) appendLine("  none")
    for (record in report.events) {
        appendLine("  ${record.event.id.padEnd(4)} ${record.event.describe()}")
        appendLine("       -> ${record.outcome}: ${record.detail}")
    }

    for (account in report.accounts) {
        appendLine()
        appendLine("${account.accountId} (${account.currency})")
        field("Closing ledger balance before fees", account.closingBeforeFees.format())
        field(
            "Fee assessments",
            account.feeEntries.zip(account.feeBasis) { entry, basis ->
                val what = if (entry.kind == EntryKind.FEE) "fee" else "fee given back"
                val link = if (entry.reversesSeq != null) ", compensates #${entry.reversesSeq}" else ""
                "Day ${entry.valueDate} closes at ${basis.format()}  ->  $what ${entry.amount.signed()} (entry #${entry.seq}$link)"
            },
        )
        field("Closing ledger balance after fees", account.closingAfterFees.format())
        if (account.restated.isNotEmpty()) {
            field("Earlier days restated", account.restated.map { "Day ${it.day}  ${it.reported.format()} -> ${it.now.format()}" })
        }
        field("Interest accrued for Day ${report.day}", account.accruals.last().format())
        field(
            "Interest accrued to date",
            "${account.accruals.total(account.currency).format()}  = ${account.accruals.joinToString(" + ") { it.format() }}",
        )
        if (account.accrualsRestated.isNotEmpty()) {
            field(
                "Earlier accruals restated",
                account.accrualsRestated.map { "Day ${it.day}  ${it.reported.format()} -> ${it.now.format()}" },
            )
        }
        if (account.capitalised != null) {
            field("Interest capitalised", "${account.capitalised.amount.signed()}  (entry #${account.capitalised.seq})")
            if (account.feesAfterInterest.isNotEmpty()) {
                field("Fees looked at again after interest", account.feesAfterInterest.map { it.describeFee() })
            }
            field("Closing ledger balance after interest", account.closing.format())
        }
        field("Active holds", account.activeHolds.format())
        field("Available balance", account.available.format())
    }

    appendLine()
    appendLine("Authorization states")
    appendAuthorizations(report.authorizations, report.unmatchedSettlements)

    appendLine()
    appendLine("Errors and warnings")
    if (report.errors.isEmpty()) appendLine("  none")
    report.errors.forEach { appendLine("  $it") }
}

/** Where everything stands once the window is closed, plus the two append-only lists in full. */
fun renderSummary(ledger: Ledger): String = buildString {
    val days = 1..ledger.config.lastDay
    appendLine(RULE)
    appendLine("SUMMARY - after Day ${ledger.config.lastDay}")
    appendLine(RULE)

    appendLine("Closing ledger balance by day")
    appendLine("  reported = what that day's own end-of-day run printed; final = how the day stands now")
    appendLine("  " + "".padEnd(18) + days.joinToString("") { "Day $it".padStart(COLUMN) })
    for (account in ledger.accounts) {
        val reported = ledger.reports.map { report -> report.accounts.single { it.accountId == account.id }.closing }
        val final = days.map { ledger.closingBalance(account.id, it) }
        appendLine("  " + "${account.id} reported".padEnd(18) + reported.joinToString("") { it.format().padStart(COLUMN) })
        appendLine("  " + "${account.id} final".padEnd(18) + final.joinToString("") { it.format().padStart(COLUMN) })
    }

    appendLine()
    appendLine("Overdraft fees - every fee entry ever written")
    val fees = ledger.entries.filter { it.kind == EntryKind.FEE || it.kind == EntryKind.FEE_REVERSAL }
    if (fees.isEmpty()) appendLine("  none")
    for (fee in fees) {
        appendLine("  ${fee.accountId}  posted Day ${fee.postedOn}  ${fee.describeFee()}")
    }
    for (account in ledger.accounts) {
        val standing = days.map { ledger.netFee(account.id, it) }.total(account.currency)
        appendLine("  ${account.id}  fees standing now: ${standing.format()}")
    }

    appendLine()
    appendLine("Interest accrued by day")
    appendLine("  reported = what that day's own run showed for that day, provisional until the window closes;")
    appendLine("  final = the schedule on the restated balances, which is what gets capitalised")
    appendLine("  " + "".padEnd(18) + days.joinToString("") { "Day $it".padStart(COLUMN) })
    for (account in ledger.accounts) {
        val reported = ledger.reports.map { report -> report.accounts.single { it.accountId == account.id }.accruals.last() }
        val final = ledger.interestSchedule(account.id, ledger.config.lastDay)
        val total = final.total(account.currency)
        val credited = ledger.entries
            .filter { it.accountId == account.id && it.kind == EntryKind.INTEREST }
            .map { it.amount }
            .total(account.currency)
        val verdict = if (total == credited) "equal" else "DIFFERENT"
        appendLine("  " + "${account.id} reported".padEnd(18) + reported.joinToString("") { it.format().padStart(COLUMN) })
        appendLine("  " + "${account.id} final".padEnd(18) + final.joinToString("") { it.format().padStart(COLUMN) })
        appendLine("  ${account.id} final accruals add up to ${total.format()}; capitalised ${credited.format()} ($verdict)")
    }

    appendLine()
    appendLine("Authorization states")
    val known = ledger.authorizations()
    val unmatched = ledger.events.filter { record ->
        val settlement = record.event as? Settlement
        settlement != null && record.outcome == Outcome.REJECTED && known.none { it.authId == settlement.authId }
    }
    appendAuthorizations(known, unmatched)

    val afterWindow = ledger.events.filter { it.receivedOn > ledger.config.lastDay }
    if (afterWindow.isNotEmpty()) {
        appendLine()
        appendLine("Received after the window closed - in no day's block, so listed here")
        for (record in afterWindow) {
            appendLine("  ${record.event.id} ${record.outcome.name.lowercase()}: ${record.detail}")
        }
    }

    appendLine()
    appendLine("Journal - every posting in the order it was written; nothing is ever changed or removed")
    appendLine("  " + "#".padEnd(5) + "posted".padEnd(8) + "value".padEnd(8) + "account".padEnd(9) + "kind".padEnd(14) + "amount".padStart(COLUMN) + "  source")
    for (entry in ledger.entries) {
        val source = entry.sourceEventId
            ?: if (entry.reversesSeq != null) "end of day, compensates #${entry.reversesSeq}" else "end of day"
        appendLine(
            "  " + entry.seq.toString().padEnd(5) + "Day ${entry.postedOn}".padEnd(8) + "Day ${entry.valueDate}".padEnd(8) +
                entry.accountId.padEnd(9) + entry.kind.name.padEnd(14) + entry.amount.signed().padStart(COLUMN) + "  " + source,
        )
    }

    appendLine()
    appendLine("Event log - every event in the order it arrived, with the decision taken")
    for (record in ledger.events) {
        appendLine(
            "  " + record.seq.toString().padEnd(4) + record.event.id.padEnd(5) + "received Day ${record.receivedOn}".padEnd(16) +
                record.outcome.name.padEnd(9) + record.event.describe(),
        )
    }
}

/** One line of text per kind of event, as it appears in the report. */
fun Event.describe(): String = when (this) {
    is Credit -> "CREDIT $accountId $amount, value Day $valueDate" + if (instalments > 1) ", in $instalments instalments" else ""
    is Debit -> "DEBIT $accountId $amount, value Day $valueDate"
    is Authorization -> "AUTHORIZATION $accountId $authId hold $amount, value Day $valueDate"
    is Settlement -> "SETTLEMENT $accountId $authId for $amount, value Day $valueDate"
    is Reversal -> "REVERSAL $accountId reverses $reversesEventId, value Day $valueDate"
}

/** `+25.00` or `-25.00`: journal amounts are shown with their sign. */
fun Money.signed(): String = (if (minor > 0) "+" else "") + format()

private fun Entry.describeFee(): String = when (kind) {
    EntryKind.FEE -> "Day $valueDate  ${amount.signed()}  overdraft fee assessed (entry #$seq)"
    else -> "Day $valueDate  ${amount.signed()}  fee reversed (entry #$seq compensates #$reversesSeq)"
}

private fun StringBuilder.appendAuthorizations(known: List<AuthView>, unmatched: List<EventRecord>) {
    if (known.isEmpty() && unmatched.isEmpty()) appendLine("  none")
    for (authorization in known) {
        val text = when (authorization.state) {
            AuthState.APPROVED -> "APPROVED       hold of ${authorization.amount} in place"
            AuthState.DECLINED -> "DECLINED       asked for ${authorization.amount}; no hold placed"
            AuthState.SETTLED -> "SETTLED        held ${authorization.amount}, settled for ${authorization.settled}; hold released"
        }
        appendLine("  ${authorization.authId.padEnd(8)}$text")
    }
    for (record in unmatched) {
        val settlement = record.event as Settlement
        appendLine("  ${settlement.authId.padEnd(8)}NOT ON RECORD  settlement ${settlement.id} rejected; nothing posted")
    }
}

private fun StringBuilder.field(label: String, value: String) = field(label, listOf(value))

/** A label followed by one value per line; an empty list prints as `none`. */
private fun StringBuilder.field(label: String, values: List<String>) {
    val shown = values.ifEmpty { listOf("none") }
    shown.forEachIndexed { index, value ->
        appendLine("  " + (if (index == 0) label else "").padEnd(LABEL) + value)
    }
}
