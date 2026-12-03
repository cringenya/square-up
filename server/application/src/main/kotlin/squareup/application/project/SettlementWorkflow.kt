package squareup.application.project

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import kotlinx.serialization.Serializable
import reactor.core.publisher.Mono
import squareup.application.exception.NotFoundFailure
import squareup.application.exception.ValidationFailure
import squareup.application.repository.ReactiveRepositories
import squareup.application.security.AccessPolicy
import squareup.application.transaction.ReactiveTransactionManager
import squareup.domain.event.Balance
import squareup.domain.event.Event
import squareup.domain.event.SettlementCalculator
import squareup.domain.event.Transfer
import squareup.domain.expense.Expense
import java.time.Instant
import kotlin.uuid.Uuid

fun interface TransferPlanner {
    fun plan(balances: List<Balance>): Mono<List<Transfer>>
}

@Serializable
data class PlannedTransfer(
    val id: String,
    val fromParticipantId: String,
    val toParticipantId: String,
    val amountKopecks: Long,
    val correctedAmountKopecks: Long? = null,
) {
    companion object {
        fun from(transfer: Transfer) = PlannedTransfer(
            Uuid.random().toString(),
            transfer.fromParticipantId.toString(),
            transfer.toParticipantId.toString(),
            transfer.amountKopecks,
        )
    }
}

@Serializable
data class SettlementRound(val number: Int, val at: String, val transfers: List<PlannedTransfer>)

@Serializable
data class SettlementLedger(val rounds: List<SettlementRound> = emptyList())

@Serializable
data class BalanceDetail(
    val expenseId: String,
    val participantId: String,
    val responsibleParticipantId: String,
    val paidKopecks: Long,
    val shareKopecks: Long,
)

data class SettlementPreview(
    val eventId: Uuid,
    val balances: List<Balance>,
    val remainingBalances: List<Balance>,
    val transfers: List<Transfer>,
    val details: List<BalanceDetail>,
    val rounds: List<SettlementRound>,
)

class SettlementWorkflow(
    private val transactions: ReactiveTransactionManager,
    private val access: AccessPolicy,
    private val planner: TransferPlanner = TransferPlanner { Mono.fromCallable { SettlementCalculator().calculateTransfers(it) } },
) {
    private val calculator = SettlementCalculator()

    fun preview(sessionId: String, eventId: Uuid): Mono<SettlementPreview> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            access.requireEventReaderAsync(repositories, actor, event).awaitSingle()
            calculate(repositories, event, ledger(repositories, eventId))
        }
    }

    fun saved(sessionId: String, eventId: Uuid): Mono<SettlementLedger> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            access.requireEventReaderAsync(repositories, actor, requireEvent(repositories, eventId)).awaitSingle()
            ledger(repositories, eventId)
        }
    }

    fun fix(sessionId: String, eventId: Uuid): Mono<SettlementLedger> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            repositories.requireOrganizer(actor, event)
            val store = repositories.requireProject()
            store.lock(eventId)
            append(repositories, event, ledger(repositories, eventId))
        }
    }

    fun correct(sessionId: String, eventId: Uuid, transferId: Uuid, amount: Long): Mono<SettlementLedger> = transactions.transaction { repositories ->
        mono {
            if (amount < 0) throw ValidationFailure("A corrected amount must be nonnegative.")
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            repositories.requireOrganizer(actor, event)
            val store = repositories.requireProject()
            store.lock(eventId)
            val current = ledger(repositories, eventId)
            val target = current.rounds.flatMap { it.transfers }.firstOrNull { it.id == transferId.toString() }
                ?: throw NotFoundFailure("Transfer was not found.")
            if ((target.correctedAmountKopecks ?: target.amountKopecks) == amount) return@mono current
            val corrected = SettlementLedger(
                current.rounds.map { round ->
                    round.copy(transfers = round.transfers.map { if (it.id == target.id) it.copy(correctedAmountKopecks = amount) else it })
                },
            )
            append(repositories, event, corrected)
        }
    }

    suspend fun appendIfFixed(repositories: ReactiveRepositories, event: Event) {
        val current = ledger(repositories, event.getId())
        if (current.rounds.isNotEmpty()) append(repositories, event, current)
    }

    private suspend fun append(repositories: ReactiveRepositories, event: Event, ledger: SettlementLedger): SettlementLedger {
        val preview = calculate(repositories, event, ledger)
        val next = if (preview.transfers.isEmpty() && ledger.rounds.isNotEmpty()) {
            ledger
        } else {
            SettlementLedger(
                ledger.rounds + SettlementRound(ledger.rounds.size + 1, Instant.now().toString(), preview.transfers.map(PlannedTransfer::from)),
            )
        }
        repositories.requireProject().write(event.getId(), SETTLEMENT, event.getId(), next)
        return next
    }

    private suspend fun calculate(repositories: ReactiveRepositories, event: Event, ledger: SettlementLedger): SettlementPreview {
        val eventId = event.getId()
        val expenses = repositories.expenses.findByEventId(eventId).awaitSingle()
        val sponsors = repositories.project?.readAll<Sponsorship>(eventId, SPONSOR).orEmpty().associate {
            Uuid.parse(it.participantId) to Uuid.parse(it.sponsorId)
        }
        val personal = calculator.calculateBalances(event, expenses)
        val responsible = personal.groupBy { responsibleParticipant(it.participantId, sponsors) }
        val balances = (personal.map { it.participantId } + responsible.keys).distinct().sorted().map { id ->
            val attributed = responsible[id].orEmpty()
            Balance(id, attributed.sumOf { it.paidKopecks }, attributed.sumOf { it.shareKopecks })
        }
        val details = expenses.flatMap { expense -> details(expense, sponsors) }
        val adjusted = applyLedger(balances, ledger)
        val transfers = try {
            planner.plan(adjusted).awaitSingle()
        } catch (_: ArithmeticException) {
            throw ValidationFailure("Settlement amounts exceed the supported range.")
        }
        return SettlementPreview(eventId, balances, adjusted, transfers, details, ledger.rounds)
    }

    private fun details(expense: Expense, sponsors: Map<Uuid, Uuid>): List<BalanceDetail> {
        val payer = expense.getPayerId()
        val shares = expense.getShares()
        return (shares.keys + payer).sorted().map { participant ->
            BalanceDetail(
                expense.getId().toString(),
                participant.toString(),
                responsibleParticipant(participant, sponsors).toString(),
                if (payer == participant) expense.getAmount().kopeck.toLong() else 0,
                shares[participant]?.kopeck?.toLong() ?: 0,
            )
        }
    }

    private fun applyLedger(balances: List<Balance>, ledger: SettlementLedger): List<Balance> {
        val adjusted = balances.associateBy { it.participantId }.toMutableMap()
        try {
            for (step in ledger.rounds.flatMap { it.transfers }) {
                val amount = step.correctedAmountKopecks ?: step.amountKopecks
                val fromId = Uuid.parse(step.fromParticipantId)
                val toId = Uuid.parse(step.toParticipantId)
                val from = adjusted[fromId] ?: Balance(fromId, 0, 0)
                val to = adjusted[toId] ?: Balance(toId, 0, 0)
                adjusted[fromId] = from.copy(paidKopecks = Math.addExact(from.paidKopecks, amount))
                adjusted[toId] = to.copy(shareKopecks = Math.addExact(to.shareKopecks, amount))
            }
        } catch (_: ArithmeticException) {
            throw ValidationFailure("Settlement amounts exceed the supported range.")
        }
        return adjusted.values.sortedBy { it.participantId }
    }

    private suspend fun ledger(repositories: ReactiveRepositories, eventId: Uuid): SettlementLedger = repositories.project?.read<SettlementLedger>(eventId, SETTLEMENT, eventId) ?: SettlementLedger()
}

fun responsibleParticipant(participant: Uuid, sponsors: Map<Uuid, Uuid>): Uuid {
    val visited = mutableSetOf<Uuid>()
    var responsible = participant
    while (true) {
        if (!visited.add(responsible)) throw ValidationFailure("Sponsorships cannot form a cycle.")
        responsible = sponsors[responsible] ?: return responsible
    }
}

suspend fun requireEvent(repositories: ReactiveRepositories, eventId: Uuid): Event = repositories.events.findById(eventId).awaitSingleOrNull() ?: throw NotFoundFailure("Event was not found.")
