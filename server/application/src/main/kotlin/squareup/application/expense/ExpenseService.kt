package squareup.application.expense

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.exception.AccessDeniedFailure
import squareup.application.exception.ConflictFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.exception.ValidationFailure
import squareup.application.project.ACTIVITY
import squareup.application.project.Activity
import squareup.application.project.EXPENSE
import squareup.application.project.ExpenseRecord
import squareup.application.project.ExpenseRevision
import squareup.application.project.ExpenseSnapshot
import squareup.application.project.FeedWriter
import squareup.application.project.SettlementWorkflow
import squareup.application.project.SplitSpecification
import squareup.application.project.lock
import squareup.application.project.read
import squareup.application.project.requireProject
import squareup.application.project.write
import squareup.application.repository.ReactiveRepositories
import squareup.application.security.AccessPolicy
import squareup.application.transaction.ReactiveTransactionManager
import squareup.application.transaction.retryingTransaction
import squareup.application.validation.validateInput
import squareup.domain.event.Event
import squareup.domain.expense.Expense
import squareup.domain.user.Participant
import squareup.domain.user.User
import squareup.domain.user.UserRole
import kotlin.uuid.Uuid

class ExpenseService(
    private val transactions: ReactiveTransactionManager,
    private val access: AccessPolicy,
    private val feed: FeedWriter = FeedWriter(),
    private val settlements: SettlementWorkflow? = null,
) {
    fun create(sessionId: String, eventId: Uuid, creation: ExpenseCreation): Mono<ExpenseProfile> = transactions.retryingTransaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            access.requireEventEditor(actor, event)
            if (creation.debtorIds?.isEmpty() == true) throw ValidationFailure("An expense needs at least one debtor.")
            val store = repositories.project
            store?.lock(eventId)
            val id = creation.clientId ?: Uuid.random()
            val split = creation.split.normalized()
            val fingerprint = creation.copy(split = split).fingerprint(actor)
            val existing = store?.read<ExpenseRecord>(eventId, EXPENSE, id)
            if (existing != null) {
                if (existing.requestFingerprint != fingerprint || existing.latest.action == "CANCELLED") {
                    throw ConflictFailure("This expense id has already been used.")
                }
                return@mono ExpenseProfile.from(requireExpense(repositories, id), existing)
            }
            if (creation.clientId != null && repositories.expenses.findById(id).awaitSingleOrNull() != null) {
                throw ConflictFailure("This expense id has already been used.")
            }
            val scope = scope(repositories, event, creation.activityId)
            val debtorIds = creation.debtorIds ?: scope
            if (!scope.containsAll(debtorIds)) throw ValidationFailure("Debtors must belong to the selected activity or event.")
            val author = requireParticipant(repositories, actor.getParticipantId())
            val payer = requireParticipant(repositories, creation.payerId)
            val debtors = debtorIds.mapTo(mutableSetOf()) { requireParticipant(repositories, it) }
            val expense = validateInput {
                Expense.Builder().withEvent(event).withAuthor(author).withName(creation.name).withAmount(creation.amount)
                    .withPayer(payer).withDebtors(debtors).withSplitRule(split.rule()).build(id)
            }
            repositories.expenses.save(expense).awaitSingle()
            val snapshot = ExpenseSnapshot.from(expense, creation.activityId?.toString(), split)
            val record = ExpenseRecord.initial(snapshot, fingerprint)
            if (store != null) {
                store.write(eventId, EXPENSE, id, record)
                settlements?.appendIfFixed(repositories, event)
                feed.reference(store, eventId, "EXPENSE", actor.getParticipantId(), id)
            }
            ExpenseProfile.from(expense, record.takeIf { store != null })
        }
    }

    fun findById(sessionId: String, expenseId: Uuid): Mono<ExpenseProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val expense = requireExpense(repositories, expenseId)
            if (!expense.hasParticipant(actor.getParticipantId())) {
                access.requireEventReaderAsync(repositories, actor, requireEvent(repositories, expense.getEventId())).awaitSingle()
            }
            profile(repositories, expense)
        }
    }

    fun findAll(sessionId: String): Mono<List<ExpenseProfile>> = transactions.transaction { repositories ->
        mono {
            access.requireAdminAsync(repositories, sessionId).awaitSingle()
            repositories.expenses.findAll().awaitSingle().map { profile(repositories, it) }
        }
    }

    fun findByEvent(sessionId: String, eventId: Uuid): Mono<List<ExpenseProfile>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            access.requireEventReaderAsync(repositories, actor, requireEvent(repositories, eventId)).awaitSingle()
            repositories.expenses.findByEventId(eventId).awaitSingle().map { profile(repositories, it) }
        }
    }

    fun findByParticipant(sessionId: String, participantId: Uuid): Mono<List<ExpenseProfile>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            if (actor.getRole() != UserRole.ADMIN && actor.getParticipantId() != participantId) throw AccessDeniedFailure()
            requireParticipant(repositories, participantId)
            repositories.expenses.findByParticipantId(participantId).awaitSingle().map { profile(repositories, it) }
        }
    }

    fun update(sessionId: String, expenseId: Uuid, update: ExpenseUpdate): Mono<ExpenseProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val expense = requireExpense(repositories, expenseId)
            val event = requireEvent(repositories, expense.getEventId())
            access.requireEventEditor(actor, event)
            val eventId = event.getId()
            val store = repositories.project
            store?.lock(eventId)
            val record = record(repositories, expense)
            requireVersion(record, update.expectedVersion)
            if (update.clearActivity && update.activityId != null) throw ValidationFailure("Choose one activity update.")
            val previous = record.latest.expense
            val activityId = if (update.clearActivity) null else update.activityId?.toString() ?: previous.activityId
            val payerId = update.payerId ?: expense.getPayerId()
            val debtorIds = update.debtorIds ?: expense.getDebtorIds()
            val split = update.split?.normalized() ?: previous.split
            val amount = update.amount ?: expense.getAmount()
            if (activityId != previous.activityId || debtorIds != expense.getDebtorIds()) {
                val scope = scope(repositories, event, activityId?.let(Uuid::parse))
                if (!scope.containsAll(debtorIds)) throw ValidationFailure("Debtors must belong to the selected activity or event.")
            }
            val splitChanged = split != previous.split || amount != expense.getAmount() || debtorIds != expense.getDebtorIds()
            val participants = updateContext(repositories, expense, payerId, debtorIds)
            val updated = validateInput {
                expense.update(update.name ?: expense.getName(), amount, payerId, debtorIds, participants, split.rule().takeIf { splitChanged })
            }
            val snapshot = ExpenseSnapshot.from(updated, activityId, split)
            if (previous == snapshot) return@mono ExpenseProfile.from(expense, record)
            val revision = record.revise(actor.getParticipantId(), "UPDATED", snapshot)
            repositories.expenses.save(updated).awaitSingle()
            if (store != null) {
                store.write(eventId, EXPENSE, expenseId, revision)
                settlements?.appendIfFixed(repositories, event)
                feed.reference(store, eventId, "EXPENSE_UPDATED", actor.getParticipantId(), expenseId)
            }
            ExpenseProfile.from(updated, revision.takeIf { store != null })
        }
    }

    fun delete(sessionId: String, expenseId: Uuid, expectedVersion: Long? = null): Mono<Unit> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val expense = requireExpense(repositories, expenseId)
            val event = requireEvent(repositories, expense.getEventId())
            access.requireEventEditor(actor, event)
            val store = repositories.project
            store?.lock(event.getId())
            val record = record(repositories, expense)
            requireVersion(record, expectedVersion)
            if (!repositories.expenses.delete(expenseId).awaitSingle()) throw NotFoundFailure("Expense was not found.")
            if (store != null) {
                val cancellation = record.revise(actor.getParticipantId(), "CANCELLED", record.latest.expense)
                store.write(event.getId(), EXPENSE, expenseId, cancellation)
                settlements?.appendIfFixed(repositories, event)
                feed.reference(store, event.getId(), "EXPENSE_CANCELLED", actor.getParticipantId(), expenseId)
            }
        }
    }

    fun history(sessionId: String, eventId: Uuid, expenseId: Uuid): Mono<List<ExpenseRevision>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            access.requireEventReaderAsync(repositories, actor, event).awaitSingle()
            val history = repositories.requireProject().read<ExpenseRecord>(eventId, EXPENSE, expenseId)
            if (history != null) return@mono history.revisions
            val expense = requireExpense(repositories, expenseId)
            if (expense.getEventId() != eventId) throw NotFoundFailure("Expense was not found.")
            record(repositories, expense).revisions
        }
    }

    private fun requireVersion(record: ExpenseRecord, expected: Long?) {
        if (expected != null && expected != record.latest.version) {
            throw ConflictFailure("Expense version is stale. Current version: ${record.latest.version}.")
        }
    }

    private suspend fun profile(repositories: ReactiveRepositories, expense: Expense): ExpenseProfile = ExpenseProfile.from(expense, repositories.project?.read<ExpenseRecord>(expense.getEventId(), EXPENSE, expense.getId()))

    private suspend fun record(repositories: ReactiveRepositories, expense: Expense): ExpenseRecord = repositories.project?.read<ExpenseRecord>(expense.getEventId(), EXPENSE, expense.getId())
        ?: ExpenseRecord.imported(ExpenseSnapshot.from(expense, null, SplitSpecification()))

    private suspend fun scope(repositories: ReactiveRepositories, event: Event, activityId: Uuid?): Set<Uuid> {
        if (activityId == null) return event.getParticipantIds()
        val activity = repositories.requireProject().read<Activity>(event.getId(), ACTIVITY, activityId)
            ?: throw NotFoundFailure("Activity was not found.")
        return activity.participantIds.map(Uuid::parse).intersect(event.getParticipantIds())
    }

    private suspend fun updateContext(
        repositories: ReactiveRepositories,
        expense: Expense,
        payerId: Uuid,
        debtorIds: Set<Uuid>,
    ): Map<Uuid, Participant> {
        if (payerId == expense.getPayerId() && debtorIds == expense.getDebtorIds()) return emptyMap()
        return (expense.getParticipantIds() + payerId + debtorIds).associateWith { requireParticipant(repositories, it) }
    }

    private suspend fun requireExpense(repositories: ReactiveRepositories, expenseId: Uuid): Expense = repositories.expenses.findById(expenseId).awaitSingleOrNull() ?: throw NotFoundFailure("Expense was not found.")

    private suspend fun requireEvent(repositories: ReactiveRepositories, eventId: Uuid): Event = repositories.events.findById(eventId).awaitSingleOrNull() ?: throw NotFoundFailure("Event was not found.")

    private suspend fun requireParticipant(repositories: ReactiveRepositories, participantId: Uuid): Participant = repositories.participants.findById(participantId).awaitSingleOrNull() ?: throw NotFoundFailure("Participant was not found.")

    private fun ExpenseCreation.fingerprint(actor: User): String = kotlinx.serialization.json.Json.encodeToString(
        listOf(
            actor.getParticipantId().toString(),
            name,
            amount.kopeck.toString(),
            payerId.toString(),
            debtorIds.orEmpty().sorted().joinToString(","),
            activityId?.toString(),
            split.mode.name,
            split.values.toSortedMap().toString(),
        ),
    )
}
