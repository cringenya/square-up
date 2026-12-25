package squareup.application.project

import reactor.core.publisher.Mono
import kotlin.uuid.Uuid

interface ProjectStore {
    fun lockEvent(eventId: Uuid): Mono<Int>

    fun formerParticipantNames(eventId: Uuid): Mono<Map<Uuid, String>>

    fun get(eventId: Uuid, kind: String, id: Uuid): Mono<String>

    fun list(eventId: Uuid, kind: String): Mono<List<String>>

    fun put(eventId: Uuid, kind: String, id: Uuid, body: String): Mono<Unit>

    fun remove(eventId: Uuid, kind: String, id: Uuid): Mono<Unit>

    fun chunk(eventId: Uuid, documentId: Uuid, part: Int): Mono<ByteArray>

    fun chunkIndices(eventId: Uuid, documentId: Uuid): Mono<List<Int>>

    fun putChunk(eventId: Uuid, documentId: Uuid, part: Int, bytes: ByteArray): Mono<Unit>

    fun removeChunks(eventId: Uuid, documentId: Uuid): Mono<Unit>

    fun enqueue(eventId: Uuid, id: Uuid, body: String): Mono<Unit>

    fun pending(): Mono<List<OutboxEntry>>

    fun acknowledge(id: Uuid): Mono<Unit>

    fun applyFeed(eventId: Uuid, id: Uuid, body: String): Mono<Unit>
}

data class OutboxEntry(val id: Uuid, val eventId: Uuid, val body: String)
