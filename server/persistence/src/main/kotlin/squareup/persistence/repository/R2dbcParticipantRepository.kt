package squareup.persistence.repository

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.repository.ReactiveParticipantRepository
import squareup.domain.user.Participant
import squareup.persistence.DbRow
import squareup.persistence.R2dbcOperations
import kotlin.uuid.Uuid

class R2dbcParticipantRepository(private val sql: R2dbcOperations) : ReactiveParticipantRepository {
    private val loaded = mutableMapOf<Uuid, Participant>()
    private val select = "SELECT p.id, p.first_name, p.last_name, u.id AS user_id FROM public.participants p LEFT JOIN public.users u ON u.participant_id = p.id"

    override fun findById(id: Uuid): Mono<Participant> = mono {
        loaded[id] ?: sql.queryOne("$select WHERE p.id = ?", listOf(id)).flatMap(::restore).awaitSingleOrNull()
    }

    override fun findAll(): Mono<List<Participant>> = mono {
        sql.query("$select ORDER BY p.id").awaitSingle().map { restore(it).awaitSingle() }
    }

    override fun save(participant: Participant): Mono<Unit> = mono {
        val id = participant.getParticipantId()
        val cached = loaded[id]
        check(cached == null || participant.replaces(cached)) { "Cannot save another instance with an already loaded id." }
        sql.update(
            "INSERT INTO public.participants (id, first_name, last_name) VALUES (?, ?, ?) ON CONFLICT (id) DO UPDATE SET first_name = EXCLUDED.first_name, last_name = EXCLUDED.last_name",
            listOf(id, participant.getFirstName(), participant.getLastName()),
        ).awaitSingle()
        loaded[id] = participant
    }

    override fun delete(id: Uuid): Mono<Boolean> = mono {
        val deleted = sql.update("DELETE FROM public.participants WHERE id = ?", listOf(id)).awaitSingle() > 0
        if (deleted) loaded.remove(id)
        deleted
    }

    fun unlinkLoadedUser(participantId: Uuid, userId: Uuid) {
        loaded[participantId]?.let { loaded[participantId] = it.unlinkUser(userId) }
    }

    fun removeEventFromLoadedHistory(eventId: Uuid) {
        for (participant in loaded.values) participant.removeEventHistory(eventId)
    }

    private fun restore(row: DbRow): Mono<Participant> = mono {
        val id = row.uuid("id")
        loaded[id] ?: run {
            val eventIds = sql.query("SELECT event_id FROM public.event_participants WHERE participant_id = ? ORDER BY event_id", listOf(id))
                .awaitSingle().mapTo(mutableSetOf()) { it.uuid("event_id") }
            val expenseIds = sql.query(
                "SELECT e.id FROM public.expenses e WHERE e.author_id = ? OR e.payer_id = ? OR EXISTS (SELECT 1 FROM public.expense_shares s WHERE s.expense_id = e.id AND s.participant_id = ?) ORDER BY e.id",
                listOf(id, id, id),
            ).awaitSingle().mapTo(mutableSetOf()) { it.uuid("id") }
            Participant.restore(row.string("first_name"), row.string("last_name"), id, row.optionalUuid("user_id"), eventIds, expenseIds)
                .also { loaded[id] = it }
        }
    }
}
