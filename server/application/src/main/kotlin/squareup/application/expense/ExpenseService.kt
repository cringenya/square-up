package squareup.application.expense

import kotlinx.coroutines.reactor.mono
import kotlin.uuid.Uuid
import squareup.application.exception.AccessDeniedFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.repository.ReactiveRepositories
import squareup.application.security.AccessPolicy
import squareup.application.transaction.ReactiveTransactionManager
import kotlinx.coroutines.reactor.awaitSingle
import reactor.core.publisher.Mono
import squareup.application.validation.validateInput
import squareup.domain.event.Event
import squareup.domain.expense.Expense
import squareup.domain.user.Participant
import squareup.domain.user.UserRole

class ExpenseService(private val transactions: ReactiveTransactionManager, private val access: AccessPolicy) {
    fun create(sessionId: String, eventId: Uuid, creation: ExpenseCreation): Mono<ExpenseProfile> = transactions.transaction { repositories -> mono {
        val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
        val event = requireEvent(repositories, eventId).awaitSingle()
        access.requireEventEditor(actor, event)
        val author = requireParticipant(repositories, actor.getParticipantId()).awaitSingle()
        val payer = requireParticipant(repositories, creation.payerId).awaitSingle()
        val debtors = creation.debtorIds.mapTo(mutableSetOf()) { requireParticipant(repositories, it).awaitSingle() }
        val expense = validateInput {
            Expense.Builder().withEvent(event).withAuthor(author).withName(creation.name).withAmount(creation.amount)
                .withPayer(payer).withDebtors(debtors).build()
        }
        repositories.expenses.save(expense).awaitSingle()
        ExpenseProfile.from(expense)
    } }

    fun findById(sessionId: String, expenseId: Uuid): Mono<ExpenseProfile> = transactions.transaction { repositories -> mono {
        val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
        val expense = requireExpense(repositories, expenseId).awaitSingle()
        if (!expense.hasParticipant(actor.getParticipantId())) {
            access.requireEventReaderAsync(repositories, actor, requireEvent(repositories, expense.getEventId()).awaitSingle()).awaitSingle()
        }
        ExpenseProfile.from(expense)
    } }

    fun findAll(sessionId: String): Mono<List<ExpenseProfile>> = transactions.transaction { repositories -> mono {
        access.requireAdminAsync(repositories, sessionId).awaitSingle()
        repositories.expenses.findAll().awaitSingle().map(ExpenseProfile::from)
    } }

    fun findByEvent(sessionId: String, eventId: Uuid): Mono<List<ExpenseProfile>> = transactions.transaction { repositories -> mono {
        val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
        val event = requireEvent(repositories, eventId).awaitSingle()
        access.requireEventReaderAsync(repositories, actor, event).awaitSingle()
        repositories.expenses.findByEventId(eventId).awaitSingle().map(ExpenseProfile::from)
    } }

    fun findByParticipant(sessionId: String, participantId: Uuid): Mono<List<ExpenseProfile>> = transactions.transaction { repositories -> mono {
        val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
        if (actor.getRole() != UserRole.ADMIN && actor.getParticipantId() != participantId) throw AccessDeniedFailure()
        requireParticipant(repositories, participantId).awaitSingle()
        repositories.expenses.findByParticipantId(participantId).awaitSingle().map(ExpenseProfile::from)
    } }

    fun update(sessionId: String, expenseId: Uuid, update: ExpenseUpdate): Mono<ExpenseProfile> = transactions.transaction { repositories -> mono {
        val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
        val expense = requireExpense(repositories, expenseId).awaitSingle()
        access.requireEventEditor(actor, requireEvent(repositories, expense.getEventId()).awaitSingle())
        val payerId = update.payerId ?: expense.getPayerId()
        val debtorIds = update.debtorIds ?: expense.getDebtorIds()
        val participants = updateContext(repositories, expense, payerId, debtorIds).awaitSingle()
        val updatedExpense = validateInput {
            expense.update(update.name ?: expense.getName(), update.amount ?: expense.getAmount(), payerId, debtorIds, participants)
        }
        repositories.expenses.save(updatedExpense).awaitSingle()
        ExpenseProfile.from(updatedExpense)
    } }

    fun delete(sessionId: String, expenseId: Uuid): Mono<Unit> = transactions.transaction { repositories -> mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val expense = requireExpense(repositories, expenseId).awaitSingle()
            access.requireEventEditor(actor, requireEvent(repositories, expense.getEventId()).awaitSingle())
            if (!repositories.expenses.delete(expenseId).awaitSingle()) throw NotFoundFailure("Expense was not found.")
    } }

    private fun updateContext(repositories: ReactiveRepositories, expense: Expense, payerId: Uuid, debtorIds: Set<Uuid>): Mono<Map<Uuid, Participant>> {
        if (payerId == expense.getPayerId() && debtorIds == expense.getDebtorIds()) return Mono.just(emptyMap())
        val ids = expense.getParticipantIds().toMutableSet()
        ids.add(payerId)
        ids.addAll(debtorIds)
        return mono { ids.associateWith { requireParticipant(repositories, it).awaitSingle() } }
    }

    private fun requireExpense(repositories: ReactiveRepositories, expenseId: Uuid): Mono<Expense> =
        repositories.expenses.findById(expenseId).switchIfEmpty(Mono.error(NotFoundFailure("Expense was not found.")))

    private fun requireEvent(repositories: ReactiveRepositories, eventId: Uuid): Mono<Event> =
        repositories.events.findById(eventId).switchIfEmpty(Mono.error(NotFoundFailure("Event was not found.")))

    private fun requireParticipant(repositories: ReactiveRepositories, participantId: Uuid): Mono<Participant> =
        repositories.participants.findById(participantId).switchIfEmpty(Mono.error(NotFoundFailure("Participant was not found.")))
}
