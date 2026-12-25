package squareup.persistence.project

import reactor.core.publisher.Mono
import squareup.application.project.OutboxEntry
import squareup.application.project.ProjectStore
import squareup.persistence.DbRow
import squareup.persistence.ProjectSql
import kotlin.uuid.Uuid

class SqlProjectStore(private val sql: ProjectSql) : ProjectStore {
    override fun lockEvent(eventId: Uuid): Mono<Int> = sql.update("UPDATE public.events SET name = name WHERE id = ?", listOf(eventId))

    override fun formerParticipantNames(eventId: Uuid): Mono<Map<Uuid, String>> = sql.query(
        """
        SELECT p.id, p.first_name, p.last_name FROM public.event_participants ep
        JOIN public.participants p ON p.id = ep.participant_id
        WHERE ep.event_id = ? AND NOT ep.active
        """.trimIndent(),
        listOf(eventId),
    ).map { rows -> rows.associate { it.uuid("id") to "${it.string("first_name")} ${it.string("last_name")}" } }

    override fun get(eventId: Uuid, kind: String, id: Uuid): Mono<String> = sql.queryOne("SELECT body FROM public.event_records WHERE event_id = ? AND kind = ? AND id = ?", listOf(eventId, kind, id))
        .map { it.string("body") }

    override fun list(eventId: Uuid, kind: String): Mono<List<String>> = sql.query("SELECT body FROM public.event_records WHERE event_id = ? AND kind = ? ORDER BY created_at, id", listOf(eventId, kind))
        .map { rows -> rows.map { it.string("body") } }

    override fun put(eventId: Uuid, kind: String, id: Uuid, body: String): Mono<Unit> = sql.update(
        "INSERT INTO public.event_records (event_id, kind, id, body) VALUES (?, ?, ?, ?) ON CONFLICT (event_id, kind, id) DO UPDATE SET body = EXCLUDED.body",
        listOf(eventId, kind, id, body),
    ).thenReturn(Unit)

    override fun remove(eventId: Uuid, kind: String, id: Uuid): Mono<Unit> = sql.update("DELETE FROM public.event_records WHERE event_id = ? AND kind = ? AND id = ?", listOf(eventId, kind, id)).thenReturn(Unit)

    override fun chunk(eventId: Uuid, documentId: Uuid, part: Int): Mono<ByteArray> = sql.queryOne("SELECT bytes FROM public.document_chunks WHERE event_id = ? AND document_id = ? AND part = ?", listOf(eventId, documentId, part))
        .map(DbRow::bytes)

    override fun chunkIndices(eventId: Uuid, documentId: Uuid): Mono<List<Int>> = sql.query("SELECT part FROM public.document_chunks WHERE event_id = ? AND document_id = ? ORDER BY part", listOf(eventId, documentId))
        .map { rows -> rows.map { it.long("part").toInt() } }

    override fun putChunk(eventId: Uuid, documentId: Uuid, part: Int, bytes: ByteArray): Mono<Unit> = sql.update("INSERT INTO public.document_chunks (event_id, document_id, part, bytes) VALUES (?, ?, ?, ?)", listOf(eventId, documentId, part, bytes)).thenReturn(Unit)

    override fun removeChunks(eventId: Uuid, documentId: Uuid): Mono<Unit> = sql.update("DELETE FROM public.document_chunks WHERE event_id = ? AND document_id = ?", listOf(eventId, documentId)).thenReturn(Unit)

    override fun enqueue(eventId: Uuid, id: Uuid, body: String): Mono<Unit> = sql.update("INSERT INTO public.feed_outbox (id, event_id, body) VALUES (?, ?, ?)", listOf(id, eventId, body)).thenReturn(Unit)

    override fun pending(): Mono<List<OutboxEntry>> = sql.query("SELECT id, event_id, body FROM public.feed_outbox ORDER BY created_at, id LIMIT 50").map { rows ->
        rows.map { OutboxEntry(it.uuid("id"), it.uuid("event_id"), it.string("body")) }
    }

    override fun acknowledge(id: Uuid): Mono<Unit> = sql.update("DELETE FROM public.feed_outbox WHERE id = ?", listOf(id)).thenReturn(Unit)

    override fun applyFeed(eventId: Uuid, id: Uuid, body: String): Mono<Unit> = sql.update(
        "INSERT INTO public.event_records (event_id, kind, id, body) SELECT id, 'feed', ?, ? FROM public.events WHERE id = ? ON CONFLICT DO NOTHING",
        listOf(id, body, eventId),
    ).thenReturn(Unit)
}
