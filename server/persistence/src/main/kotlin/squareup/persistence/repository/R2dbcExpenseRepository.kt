package squareup.persistence.repository

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.repository.ReactiveExpenseRepository
import squareup.domain.expense.Expense
import squareup.domain.money.Money
import squareup.persistence.DbRow
import squareup.persistence.R2dbcOperations
import kotlin.uuid.Uuid

class R2dbcExpenseRepository(
    private val sql: R2dbcOperations,
    private val participants: R2dbcParticipantRepository,
    private val events: R2dbcEventRepository,
) : ReactiveExpenseRepository {
    private val loaded = mutableMapOf<Uuid, Expense>()
    private val select = "SELECT e.id, e.event_id, e.name, e.amount_kopecks, e.payer_id, e.author_id FROM public.expenses e"

    override fun findById(id: Uuid): Mono<Expense> = mono {
        loaded[id] ?: sql.queryOne("$select WHERE e.id = ?", listOf(id)).flatMap(::restore).awaitSingleOrNull()
    }

    override fun findAll(): Mono<List<Expense>> = mono {
        sql.query("$select ORDER BY e.id").awaitSingle().map { restore(it).awaitSingle() }
    }

    override fun findByEventId(eventId: Uuid): Mono<List<Expense>> = mono {
        sql.query("$select WHERE e.event_id = ? ORDER BY e.id", listOf(eventId)).awaitSingle().map { restore(it).awaitSingle() }
    }

    override fun findByParticipantId(participantId: Uuid): Mono<List<Expense>> = mono {
        sql.query(
            "$select WHERE e.author_id = ? OR e.payer_id = ? OR EXISTS (SELECT 1 FROM public.expense_shares s WHERE s.expense_id = e.id AND s.participant_id = ?) ORDER BY e.id",
            listOf(participantId, participantId, participantId),
        ).awaitSingle().map { restore(it).awaitSingle() }
    }

    override fun save(expense: Expense): Mono<Unit> = mono {
        val id = expense.getId()
        val cached = loaded[id]
        check(cached == null || expense.replaces(cached)) { "Cannot save another instance with an already loaded id." }
        val count = sql.update(
            "INSERT INTO public.expenses (id, event_id, name, amount_kopecks, payer_id, author_id) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, amount_kopecks = EXCLUDED.amount_kopecks, payer_id = EXCLUDED.payer_id WHERE expenses.event_id = EXCLUDED.event_id AND expenses.author_id = EXCLUDED.author_id",
            listOf(id, expense.getEventId(), expense.getName(), expense.getAmount().kopeck.toLong(), expense.getPayerId(), expense.getAuthorId()),
        ).awaitSingle()
        check(count == 1) { "Cannot change expense's event or author." }
        sql.update("DELETE FROM public.expense_shares WHERE expense_id = ?", listOf(id)).awaitSingle()
        for ((participantId, share) in expense.getShares()) {
            sql.update(
                "INSERT INTO public.expense_shares (expense_id, participant_id, amount_kopecks) VALUES (?, ?, ?)",
                listOf(id, participantId, share.kopeck.toLong()),
            ).awaitSingle()
        }
        loaded[id] = expense
    }

    override fun delete(id: Uuid): Mono<Boolean> = mono {
        val expense = findById(id).awaitSingleOrNull()
        if (expense == null) {
            false
        } else {
            val event = checkNotNull(events.findById(expense.getEventId()).awaitSingleOrNull()) { "Expense must have an event." }
            val affected = expense.getParticipantIds().associateWith {
                checkNotNull(participants.findById(it).awaitSingleOrNull()) { "Expense must have existing participants." }
            }
            sql.update("DELETE FROM public.expense_shares WHERE expense_id = ?", listOf(id)).awaitSingle()
            val deleted = sql.update("DELETE FROM public.expenses WHERE id = ?", listOf(id)).awaitSingle() > 0
            if (deleted) {
                event.removeExpense(expense, affected)
                loaded.remove(id)
            }
            deleted
        }
    }

    private fun restore(row: DbRow): Mono<Expense> = mono {
        val id = row.uuid("id")
        loaded[id] ?: run {
            val event = checkNotNull(events.findById(row.uuid("event_id")).awaitSingleOrNull()) { "Cannot restore expense with missing event." }
            val payer = checkNotNull(participants.findById(row.uuid("payer_id")).awaitSingleOrNull()) { "Cannot restore expense with missing payer." }
            val author = checkNotNull(participants.findById(row.uuid("author_id")).awaitSingleOrNull()) { "Cannot restore expense with missing author." }
            val shares = sql.query(
                "SELECT participant_id, amount_kopecks FROM public.expense_shares WHERE expense_id = ? ORDER BY participant_id",
                listOf(id),
            ).awaitSingle().associate { it.uuid("participant_id") to Money(it.long("amount_kopecks").toUInt()) }
            val debtors = shares.keys.mapTo(mutableSetOf()) {
                checkNotNull(participants.findById(it).awaitSingleOrNull()) { "Cannot restore expense with missing debtor." }
            }
            Expense.Builder().restore(
                row.string("name"),
                Money(row.long("amount_kopecks").toUInt()),
                payer,
                debtors,
                author,
                event,
                shares,
                id,
            ).also { loaded[id] = it }
        }
    }
}
