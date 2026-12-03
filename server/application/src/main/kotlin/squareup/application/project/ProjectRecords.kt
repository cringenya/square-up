package squareup.application.project

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import squareup.application.exception.AccessDeniedFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.exception.ValidationFailure
import squareup.application.repository.ReactiveRepositories
import squareup.domain.event.Event
import squareup.domain.expense.Expense
import squareup.domain.expense.SplitRule
import squareup.domain.money.Money
import squareup.domain.user.User
import squareup.domain.user.UserRole
import java.time.Instant
import kotlin.uuid.Uuid

const val ORGANIZER = "organizer"
const val ACTIVITY = "activity"
const val SPONSOR = "sponsor"
const val EXPENSE = "expense"
const val SETTLEMENT = "settlement"
const val DOCUMENT = "document"
const val FEED = "feed"

fun ReactiveRepositories.requireProject(): ProjectStore = project ?: throw NotFoundFailure("Event workflows are unavailable.")

suspend inline fun <reified T> ProjectStore.read(eventId: Uuid, kind: String, id: Uuid): T? = get(eventId, kind, id).awaitSingleOrNull()?.let { Json.decodeFromString<T>(it) }

suspend inline fun <reified T> ProjectStore.readAll(eventId: Uuid, kind: String): List<T> = list(eventId, kind).awaitSingle().map { Json.decodeFromString<T>(it) }

suspend inline fun <reified T> ProjectStore.write(eventId: Uuid, kind: String, id: Uuid, value: T) {
    put(eventId, kind, id, Json.encodeToString(value)).awaitSingle()
}

suspend fun ProjectStore.lock(eventId: Uuid) {
    if (lockEvent(eventId).awaitSingle() != 1) throw NotFoundFailure("Event was not found.")
}

suspend fun ReactiveRepositories.requireOrganizer(actor: User, event: Event) {
    if (actor.getRole() == UserRole.ADMIN) return
    val owner = requireProject().read<String>(event.getId(), ORGANIZER, event.getId())
    if (owner == actor.getParticipantId().toString()) return
    if (owner == null &&
        event.getParticipantIds().sorted().firstOrNull {
            participants.findById(it).awaitSingleOrNull()?.hasUserId() == true
        } == actor.getParticipantId()
    ) {
        return
    }
    throw AccessDeniedFailure()
}

@Serializable
data class Activity(val id: String, val name: String, val participantIds: Set<String>)

@Serializable
data class Sponsorship(val participantId: String, val sponsorId: String)

@Serializable
enum class SplitMode { EQUAL, WEIGHTED, EXACT }

@Serializable
data class SplitSpecification(val mode: SplitMode = SplitMode.EQUAL, val values: Map<String, Long> = emptyMap()) {
    fun normalized(): SplitSpecification {
        val mapped = values.mapKeys { parseProjectId(it.key).toString() }
        if (mapped.size != values.size) throw ValidationFailure("Specify one share value per participant.")
        return copy(values = mapped)
    }

    fun rule(): SplitRule = when (mode) {
        SplitMode.EQUAL -> {
            if (values.isNotEmpty()) throw ValidationFailure("Equal splitting does not accept values.")
            SplitRule.Equal
        }

        SplitMode.WEIGHTED -> SplitRule.Weighted(values.mapKeys { parseProjectId(it.key) })
        SplitMode.EXACT -> SplitRule.Exact(
            values.mapKeys { parseProjectId(it.key) }.mapValues {
                if (it.value !in 0..UInt.MAX_VALUE.toLong()) throw ValidationFailure("Exact shares must be valid kopeck amounts.")
                Money(it.value.toUInt())
            },
        )
    }
}

fun parseProjectId(value: String): Uuid = try {
    Uuid.parse(value)
} catch (_: IllegalArgumentException) {
    throw ValidationFailure("Invalid UUID.")
}

@Serializable
data class ExpenseSnapshot(
    val name: String,
    val amountKopecks: Long,
    val payerId: String,
    val authorId: String,
    val shares: Map<String, Long>,
    val activityId: String?,
    val split: SplitSpecification,
) {
    companion object {
        fun from(expense: Expense, activityId: String?, split: SplitSpecification): ExpenseSnapshot = ExpenseSnapshot(
            expense.getName(),
            expense.getAmount().kopeck.toLong(),
            expense.getPayerId().toString(),
            expense.getAuthorId().toString(),
            expense.getShares().mapKeys { it.key.toString() }.mapValues { it.value.kopeck.toLong() },
            activityId,
            split,
        )
    }
}

@Serializable
data class ExpenseRevision(
    val version: Long,
    val editorId: String,
    val action: String,
    val at: String?,
    val expense: ExpenseSnapshot,
)

@Serializable
data class ExpenseRecord(val requestFingerprint: String? = null, val revisions: List<ExpenseRevision>) {
    val latest: ExpenseRevision
        get() = revisions.last()

    fun revise(editor: Uuid, action: String, expense: ExpenseSnapshot): ExpenseRecord = copy(revisions = revisions + ExpenseRevision(latest.version + 1, editor.toString(), action, Instant.now().toString(), expense))

    companion object {
        fun initial(expense: ExpenseSnapshot, requestFingerprint: String): ExpenseRecord = ExpenseRecord(requestFingerprint, listOf(ExpenseRevision(1, expense.authorId, "CREATED", Instant.now().toString(), expense)))

        fun imported(expense: ExpenseSnapshot): ExpenseRecord = ExpenseRecord(revisions = listOf(ExpenseRevision(0, expense.authorId, "IMPORTED", null, expense)))
    }
}

@Serializable
data class FeedEntry(
    val id: String,
    val type: String,
    val authorId: String,
    val at: String,
    val referenceId: String? = null,
    val text: String? = null,
)

class FeedWriter(private val asynchronous: Boolean = false) {
    suspend fun add(store: ProjectStore, eventId: Uuid, entry: FeedEntry) {
        val id = Uuid.parse(entry.id)
        if (asynchronous && entry.type != "MESSAGE") {
            store.enqueue(eventId, id, Json.encodeToString(entry)).awaitSingle()
        } else {
            store.applyFeed(eventId, id, Json.encodeToString(entry)).awaitSingle()
        }
    }

    suspend fun reference(store: ProjectStore, eventId: Uuid, type: String, author: Uuid, reference: Uuid) {
        add(store, eventId, FeedEntry(Uuid.random().toString(), type, author.toString(), Instant.now().toString(), reference.toString()))
    }
}
