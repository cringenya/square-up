package squareup.persistence.repository

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.repository.ReactiveEventRepository
import squareup.domain.event.Event
import squareup.persistence.DbRow
import squareup.persistence.R2dbcOperations
import kotlin.uuid.Uuid

class R2dbcEventRepository(
    private val sql: R2dbcOperations,
    private val participants: R2dbcParticipantRepository,
) : ReactiveEventRepository {
    private val loaded = mutableMapOf<Uuid, Event>()

    override fun findById(id: Uuid): Mono<Event> = mono {
        loaded[id] ?: sql.queryOne("SELECT id, name FROM public.events WHERE id = ?", listOf(id)).flatMap(::restore).awaitSingleOrNull()
    }

    override fun findAll(): Mono<List<Event>> = mono {
        sql.query("SELECT id, name FROM public.events ORDER BY id").awaitSingle().map { restore(it).awaitSingle() }
    }

    override fun findByParticipantId(participantId: Uuid, activeOnly: Boolean): Mono<List<Event>> = mono {
        sql.query(
            "SELECT e.id, e.name FROM public.events e JOIN public.event_participants p ON p.event_id = e.id WHERE p.participant_id = ? AND (NOT ? OR p.active) ORDER BY e.id",
            listOf(participantId, activeOnly),
        ).awaitSingle().map { restore(it).awaitSingle() }
    }

    override fun save(event: Event): Mono<Unit> = mono {
        val id = event.getId()
        val cached = loaded[id]
        check(cached == null || event.replaces(cached)) { "Cannot save another instance with an already loaded id." }
        sql.update("INSERT INTO public.events (id, name) VALUES (?, ?) ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name", listOf(id, event.getName())).awaitSingle()
        sql.update("UPDATE public.event_participants SET active = FALSE WHERE event_id = ?", listOf(id)).awaitSingle()
        for (participantId in event.getParticipantIds()) {
            sql.update(
                "INSERT INTO public.event_participants (event_id, participant_id, active) VALUES (?, ?, TRUE) ON CONFLICT (event_id, participant_id) DO UPDATE SET active = TRUE",
                listOf(id, participantId),
            ).awaitSingle()
        }
        loaded[id] = event
    }

    override fun delete(id: Uuid): Mono<Boolean> = mono {
        sql.update("DELETE FROM public.event_participants WHERE event_id = ?", listOf(id)).awaitSingle()
        val deleted = sql.update("DELETE FROM public.events WHERE id = ?", listOf(id)).awaitSingle() > 0
        if (deleted) {
            participants.removeEventFromLoadedHistory(id)
            loaded.remove(id)
        }
        deleted
    }

    private fun restore(row: DbRow): Mono<Event> = mono {
        val id = row.uuid("id")
        loaded[id] ?: run {
            val members = sql.query(
                "SELECT participant_id FROM public.event_participants WHERE event_id = ? AND active ORDER BY participant_id",
                listOf(id),
            ).awaitSingle().mapTo(mutableSetOf()) { member ->
                checkNotNull(participants.findById(member.uuid("participant_id")).awaitSingleOrNull()) {
                    "Cannot restore event with missing participant."
                }
            }
            val expenseIds = sql.query("SELECT id FROM public.expenses WHERE event_id = ? ORDER BY id", listOf(id))
                .awaitSingle().map { it.uuid("id") }
            Event.Builder().restore(row.string("name"), members, id, expenseIds).also { loaded[id] = it }
        }
    }
}
