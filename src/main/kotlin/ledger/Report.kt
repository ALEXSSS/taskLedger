package ledger

private const val WIDTH = 100
private const val LABEL = 40
private const val COLUMN = 12
private const val DAYS_PER_LINE = 6

fun renderReplay(ledger: Ledger): String =
    ((1 until ledger.today).map { renderDay(ledger.report(it)) } + renderSummary(ledger)).joinToString("\n")

fun renderDay(report: DayReport): String = buildString {
    heading("DAY ${report.day} - end of day")
    section(
        "Events received",
        report.events.flatMap {
            listOf("${it.event.id.padEnd(4)} ${it.event.describe()}", "     -> ${it.outcome}: ${it.detail}")
        },
    )
    for (account in report.accounts) {
        appendLine()
        appendLine("${account.accountId} (${account.currency})")
        field("Closing ledger balance before fees", account.closingBeforeFees.format())
        field("Fee assessments", account.feeEntries.map { it.describeAssessment() }.ifEmpty { listOf("none") })
        field(
            "Credited interest corrected",
            account.interestCorrections.map { "Day ${it.valueDate}  ${it.amount.signed()}  (entry #${it.seq})" },
        )
        field("Closing ledger balance after fees", account.closingAfterFees.format())
        field("Earlier days restated", account.restated.map { it.describe() })
        field("Interest accrued for Day ${report.day}", account.accruals.last().format())
        val thisPeriod = account.accruals.drop(report.periodStart - 1)
        field(
            "Interest accrued to date",
            "${thisPeriod.total(account.currency).format()}  = ${thisPeriod.joinToString(" + ") { it.format() }}",
        )
        field("Earlier accruals restated", account.accrualsRestated.map { it.describe() })
        account.interestCredit?.let { credit ->
            field("Interest capitalised", "${credit.amount.signed()}  (entry #${credit.seq})")
            field("Closing ledger balance after interest", account.closing.format())
        }
        field("Active holds", account.activeHolds.format())
        field("Available balance", account.available.format())
    }
    appendLine()
    section("Authorization states", describeAuthorizations(report.authorizations, report.unmatchedSettlements))
    appendLine()
    section("Errors and warnings", report.errors)
}

fun renderSummary(ledger: Ledger): String = buildString {
    val lastClosed = ledger.today - 1
    heading("SUMMARY - after Day $lastClosed")

    appendLine("Closing ledger balance by day")
    appendLine("  reported = what that day's own end-of-day run printed; final = how the day stands now")
    table(
        lastClosed,
        ledger.accounts.map { account ->
            DayRows(
                account.id,
                reported = (1..lastClosed).map { ledger.closingBalances(account.id, it, asOf = it).last() },
                now = ledger.closingBalances(account.id, lastClosed, asOf = lastClosed),
            )
        },
    )

    appendLine()
    val fees = ledger.entries.filter { it.kind.isFee }
    section(
        "Overdraft fees - every fee entry ever written",
        fees.map { "${it.accountId}  posted Day ${it.postedOn}  ${it.describeFee()}" }.ifEmpty { listOf("none") } +
            ledger.accounts.map { account ->
                val standing = fees.filter { it.accountId == account.id }.map { it.amount }.total(account.currency)
                "${account.id}  fees standing now: ${standing.format()}"
            },
    )

    appendLine()
    appendLine("Interest accrued by day")
    appendLine("  reported = what that day's own run showed for that day, provisional until the window closes;")
    appendLine("  final = the schedule on the restated balances, which is what gets capitalised")
    val lastCreditDay = lastClosed - lastClosed % ledger.config.interestPeriodDays
    table(
        lastClosed,
        ledger.accounts.map { account ->
            val accruals = ledger.dailyAccruals(account.id, lastClosed, asOf = lastClosed)
            val due = accruals.take(lastCreditDay).total(account.currency)
            val credited = ledger.entries.filter { it.accountId == account.id && it.kind.isInterest }
                .map { it.amount }.total(account.currency)
            val verdict = if (due == credited) "equal" else "DIFFERENT"
            val pending = accruals.drop(lastCreditDay)
            DayRows(
                account.id,
                reported = (1..lastClosed).map { ledger.dailyAccruals(account.id, it, asOf = it).last() },
                now = accruals,
                note = "final accruals add up to ${due.format()}; capitalised ${credited.format()} ($verdict)" +
                    if (pending.isEmpty()) ""
                    else "; ${pending.total(account.currency).format()} accrued since, not credited yet",
            )
        },
    )

    appendLine()
    section("Authorization states", describeAuthorizations(ledger.authorizations(), ledger.unmatchedSettlements()))

    val afterWindow = ledger.events.filter { it.receivedOn > (ledger.config.lastDay ?: Int.MAX_VALUE) }
    if (afterWindow.isNotEmpty()) {
        appendLine()
        section(
            "Received after the window closed - in no day's block, so listed here",
            afterWindow.map { "${it.event.id} ${it.outcome.name.lowercase()}: ${it.detail}" },
        )
    }

    appendLine()
    appendLine("Journal - every posting in the order it was written; nothing is ever changed or removed")
    val kindWidth = if (ledger.entries.any { it.kind == EntryKind.INTEREST_CORRECTION }) 20 else 13
    val row = "  %-4s %-7s %-7s %-8s %-${kindWidth}s %${COLUMN}s  %s"
    appendLine(row.format("#", "posted", "value", "account", "kind", "amount", "source"))
    for (entry in ledger.entries) {
        appendLine(
            row.format(
                entry.seq, "Day ${entry.postedOn}", "Day ${entry.valueDate}", entry.accountId, entry.kind,
                entry.amount.signed(), entry.describeSource(),
            ),
        )
    }

    appendLine()
    appendLine("Event log - every event in the order it arrived, with the decision taken")
    for (record in ledger.events) {
        appendLine(
            "  %-3s %-4s %-15s %-8s %s".format(
                record.seq, record.event.id, "received Day ${record.receivedOn}", record.outcome, record.event.describe(),
            ),
        )
    }
}

private fun Event.describe(): String = when (this) {
    is Credit -> "CREDIT $accountId $amount, value Day $valueDate" + if (instalments > 1) ", in $instalments instalments" else ""
    is Debit -> "DEBIT $accountId $amount, value Day $valueDate"
    is Authorization -> "AUTHORIZATION $accountId $authId hold $amount, value Day $valueDate"
    is Settlement -> "SETTLEMENT $accountId $authId for $amount, value Day $valueDate"
    is Reversal -> "REVERSAL $accountId reverses $reversesEventId, value Day $valueDate"
}

private fun Entry.describeAssessment(): String {
    val what = if (kind == EntryKind.FEE) "fee" else "fee given back"
    val link = if (reversesSeq != null) ", compensates #$reversesSeq" else ""
    return "Day $valueDate closes at ${closingWithoutFee?.format()}  ->  $what ${amount.signed()} (entry #$seq$link)"
}

private fun Entry.describeFee(): String = "Day $valueDate  ${amount.signed()}  " +
    if (kind == EntryKind.FEE) "overdraft fee assessed (entry #$seq)" else "fee reversed (entry #$seq compensates #$reversesSeq)"

private fun Entry.describeSource(): String = sourceEventId ?: when (kind) {
    EntryKind.FEE_REVERSAL -> "end of day, compensates #$reversesSeq"
    EntryKind.INTEREST_CORRECTION -> "end of day, corrects the interest credited on Day $valueDate"
    else -> "end of day"
}

private fun Restatement.describe(): String = "Day $day  ${reported.format()} -> ${now.format()}"

private fun describeAuthorizations(known: List<AuthView>, unmatched: List<EventRecord>): List<String> =
    known.map {
        it.authId.padEnd(7) + " " + when (it.state) {
            AuthState.APPROVED -> "APPROVED       hold of ${it.amount} in place"
            AuthState.DECLINED -> "DECLINED       asked for ${it.amount}; no hold placed"
            AuthState.SETTLED -> "SETTLED        held ${it.amount}, settled for ${it.settled}; hold released"
        }
    } + unmatched.map {
        "${(it.event as Settlement).authId.padEnd(7)} NOT ON RECORD  settlement ${it.event.id} rejected; nothing posted"
    }

private fun StringBuilder.heading(text: String) {
    appendLine("=".repeat(WIDTH))
    appendLine(text)
    appendLine("=".repeat(WIDTH))
}

private fun StringBuilder.section(title: String, lines: List<String>) {
    appendLine(title)
    lines.ifEmpty { listOf("none") }.forEach { appendLine("  $it") }
}

/** The label stands before the first value only. No values, no line. */
private fun StringBuilder.field(label: String, values: List<String>) =
    values.forEachIndexed { index, value -> appendLine("  " + (if (index == 0) label else "").padEnd(LABEL) + value) }

private fun StringBuilder.field(label: String, value: String) = field(label, listOf(value))

private class DayRows(val accountId: String, val reported: List<Money>, val now: List<Money>, val note: String? = null)

/** A column per day; a longer run continues below. A wide amount still gets a space before it. */
private fun StringBuilder.table(lastDay: Int, accounts: List<DayRows>) {
    for (days in (1..lastDay).chunked(DAYS_PER_LINE)) {
        fun row(label: String, cell: (Int) -> String) =
            appendLine("  " + label.padEnd(18) + days.joinToString("") { " " + cell(it).padStart(COLUMN - 1) })
        row("") { "Day $it" }
        for (account in accounts) {
            row("${account.accountId} reported") { account.reported[it - 1].format() }
            row("${account.accountId} final") { account.now[it - 1].format() }
            if (account.note != null && days.last() == lastDay) appendLine("  ${account.accountId} ${account.note}")
        }
    }
}
