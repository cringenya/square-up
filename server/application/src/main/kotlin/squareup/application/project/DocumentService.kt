package squareup.application.project

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import kotlinx.serialization.Serializable
import reactor.core.publisher.Mono
import squareup.application.exception.AccessDeniedFailure
import squareup.application.exception.ConflictFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.exception.ValidationFailure
import squareup.application.security.AccessPolicy
import squareup.application.transaction.ReactiveTransactionManager
import squareup.application.transaction.retryingTransaction
import squareup.domain.user.User
import squareup.domain.user.UserRole
import java.util.Base64
import kotlin.uuid.Uuid

const val DOCUMENT_PART_SIZE = 262_144
const val DOCUMENT_MAX_SIZE = 10_485_760

@Serializable
data class Document(
    val id: String,
    val name: String,
    val contentType: String,
    val sizeBytes: Int,
    val authorId: String,
    val audience: Set<String> = emptySet(),
    val activityId: String? = null,
    val expenseId: String? = null,
    val complete: Boolean = false,
) {
    val partCount: Int
        get() = (sizeBytes + DOCUMENT_PART_SIZE - 1) / DOCUMENT_PART_SIZE

    fun visibleTo(actor: User): Boolean = actor.getRole() == UserRole.ADMIN ||
        audience.isEmpty() ||
        actor.getParticipantId().toString() in audience ||
        authorId == actor.getParticipantId().toString()
}

@Serializable
data class DocumentUpload(val document: Document, val receivedParts: List<Int>, val partSize: Int = DOCUMENT_PART_SIZE)

data class DocumentContent(val document: Document, val bytes: ByteArray) {
    override fun equals(other: Any?): Boolean = other is DocumentContent && document == other.document && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * document.hashCode() + bytes.contentHashCode()
}

class DocumentService(
    private val transactions: ReactiveTransactionManager,
    private val access: AccessPolicy,
    private val feed: FeedWriter,
) {
    fun list(sessionId: String, eventId: Uuid): Mono<List<Document>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            access.requireEventReaderAsync(repositories, actor, requireEvent(repositories, eventId)).awaitSingle()
            repositories.requireProject().readAll<Document>(eventId, DOCUMENT).filter { it.complete && it.visibleTo(actor) }
        }
    }

    fun start(sessionId: String, eventId: Uuid, draft: Document): Mono<DocumentUpload> = transactions.retryingTransaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            access.requireEventEditor(actor, event)
            val store = repositories.requireProject()
            store.lock(eventId)
            val id = parseProjectId(draft.id)
            val requested = draft.copy(id = id.toString(), authorId = actor.getParticipantId().toString(), complete = false)
            val existing = store.read<Document>(eventId, DOCUMENT, id)
            if (existing != null) {
                requireOwner(existing, actor)
                if (existing.copy(complete = false) != requested) throw ConflictFailure("This document id has already been used.")
                return@mono DocumentUpload(existing, store.chunkIndices(eventId, id).awaitSingle())
            }
            requireProjectText(draft.name, 255, "File name")
            if (draft.name.any { it.isISOControl() || it == '/' || it == '\\' } || draft.name in setOf(".", "..")) {
                throw ValidationFailure("File name is invalid.")
            }
            if (draft.contentType.length > 127 || !draft.contentType.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9.+-]*/[a-zA-Z0-9][a-zA-Z0-9.+-]*"))) {
                throw ValidationFailure("File content type is invalid.")
            }
            if (draft.sizeBytes !in 1..DOCUMENT_MAX_SIZE) throw ValidationFailure("File size must be from 1 byte to 10 MiB.")
            if (draft.audience.isNotEmpty()) validateMembers(event, draft.audience.map(::parseProjectId).toSet())
            if (draft.activityId != null && draft.expenseId != null) throw ValidationFailure("Choose one document attachment.")
            if (draft.activityId != null && store.read<Activity>(eventId, ACTIVITY, parseProjectId(draft.activityId)) == null) {
                throw NotFoundFailure("Activity was not found.")
            }
            draft.expenseId?.let {
                val expense = repositories.expenses.findById(parseProjectId(it)).awaitSingleOrNull()
                if (expense == null || expense.getEventId() != eventId) throw NotFoundFailure("Expense was not found.")
            }
            store.write(eventId, DOCUMENT, id, requested)
            DocumentUpload(requested, emptyList())
        }
    }

    fun status(sessionId: String, eventId: Uuid, id: Uuid): Mono<DocumentUpload> = withUpload(sessionId, eventId, id, false) { store, doc ->
        DocumentUpload(doc, store.chunkIndices(eventId, id).awaitSingle())
    }

    fun part(sessionId: String, eventId: Uuid, id: Uuid, index: Int, base64: String): Mono<DocumentUpload> = withUpload(sessionId, eventId, id, true) { store, doc ->
        if (index !in 0 until doc.partCount || base64.length > ((DOCUMENT_PART_SIZE + 2) / 3) * 4) {
            throw ValidationFailure("Invalid document part.")
        }
        val bytes = try {
            Base64.getDecoder().decode(base64)
        } catch (_: IllegalArgumentException) {
            throw ValidationFailure("Document part must be Base64 encoded.")
        }
        val length = minOf(DOCUMENT_PART_SIZE, doc.sizeBytes - index * DOCUMENT_PART_SIZE)
        if (bytes.size != length) throw ValidationFailure("Document part has the wrong length.")
        val existing = store.chunk(eventId, id, index).awaitSingleOrNull()
        if (existing == null && !doc.complete) {
            store.putChunk(eventId, id, index, bytes).awaitSingle()
        } else if (existing == null || !existing.contentEquals(bytes)) {
            throw ConflictFailure("Different content is already stored for this part.")
        }
        DocumentUpload(doc, store.chunkIndices(eventId, id).awaitSingle())
    }

    fun complete(sessionId: String, eventId: Uuid, id: Uuid): Mono<Document> = withUpload(sessionId, eventId, id, true) { store, doc ->
        if (doc.complete) return@withUpload doc
        if (store.chunkIndices(eventId, id).awaitSingle().size != doc.partCount) throw ConflictFailure("Upload has missing parts.")
        val document = doc.copy(complete = true)
        store.write(eventId, DOCUMENT, id, document)
        feed.reference(store, eventId, "DOCUMENT", Uuid.parse(document.authorId), id)
        document
    }

    fun delete(sessionId: String, eventId: Uuid, id: Uuid): Mono<Unit> = transactions.retryingTransaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val store = repositories.requireProject()
            store.lock(eventId)
            access.requireEventEditor(actor, requireEvent(repositories, eventId))
            val document = store.read<Document>(eventId, DOCUMENT, id) ?: return@mono
            if (document.authorId != actor.getParticipantId().toString()) throw AccessDeniedFailure()
            store.removeChunks(eventId, id).awaitSingle()
            store.remove(eventId, DOCUMENT, id).awaitSingle()
        }
    }

    fun download(sessionId: String, eventId: Uuid, id: Uuid): Mono<DocumentContent> = transactions.retryingTransaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val store = repositories.requireProject()
            store.lock(eventId)
            access.requireEventReaderAsync(repositories, actor, requireEvent(repositories, eventId)).awaitSingle()
            val document = requireDocument(store, eventId, id)
            if (!document.complete || !document.visibleTo(actor)) throw NotFoundFailure("Document was not found.")
            val bytes = ByteArray(document.sizeBytes)
            for (index in 0 until document.partCount) {
                store.chunk(eventId, id, index).awaitSingle().copyInto(bytes, index * DOCUMENT_PART_SIZE)
            }
            DocumentContent(document, bytes)
        }
    }

    private fun <T : Any> withUpload(
        sessionId: String,
        eventId: Uuid,
        id: Uuid,
        lock: Boolean,
        block: suspend (ProjectStore, Document) -> T,
    ): Mono<T> = transactions.retryingTransaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            access.requireEventEditor(actor, requireEvent(repositories, eventId))
            val store = repositories.requireProject()
            if (lock) store.lock(eventId)
            val document = requireDocument(store, eventId, id)
            requireOwner(document, actor)
            block(store, document)
        }
    }

    private suspend fun requireDocument(store: ProjectStore, eventId: Uuid, id: Uuid): Document = store.read<Document>(eventId, DOCUMENT, id) ?: throw NotFoundFailure("Document was not found.")

    private fun requireOwner(document: Document, actor: User) {
        if (actor.getRole() != UserRole.ADMIN && document.authorId != actor.getParticipantId().toString()) throw AccessDeniedFailure()
    }
}
