package squareup.application.project

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.exception.ConflictFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.exception.ValidationFailure
import squareup.application.security.AccessPolicy
import squareup.application.transaction.ReactiveTransactionManager
import squareup.domain.event.Event
import java.time.Instant
import kotlin.uuid.Uuid

class CollaborationService(
    private val transactions: ReactiveTransactionManager,
    private val access: AccessPolicy,
    private val feed: FeedWriter,
    private val settlements: SettlementWorkflow,
) {
    fun activities(sessionId: String, eventId: Uuid): Mono<List<Activity>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            access.requireEventReaderAsync(repositories, actor, requireEvent(repositories, eventId)).awaitSingle()
            repositories.requireProject().readAll<Activity>(eventId, ACTIVITY)
        }
    }

    fun saveActivity(sessionId: String, eventId: Uuid, id: Uuid?, name: String, members: Set<Uuid>): Mono<Activity> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            access.requireEventEditor(actor, event)
            validateMembers(event, members)
            requireProjectText(name, 200, "Activity name")
            val store = repositories.requireProject()
            store.lock(eventId)
            if (id != null && store.read<Activity>(eventId, ACTIVITY, id) == null) throw NotFoundFailure("Activity was not found.")
            val activityId = id ?: Uuid.random()
            val activity = Activity(activityId.toString(), name, members.map { it.toString() }.toSet())
            store.write(eventId, ACTIVITY, activityId, activity)
            activity
        }
    }

    fun sponsorships(sessionId: String, eventId: Uuid): Mono<List<Sponsorship>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            access.requireEventReaderAsync(repositories, actor, requireEvent(repositories, eventId)).awaitSingle()
            repositories.requireProject().readAll<Sponsorship>(eventId, SPONSOR)
        }
    }

    fun sponsor(sessionId: String, eventId: Uuid, participantId: Uuid, sponsorId: Uuid?): Mono<Unit> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            repositories.requireOrganizer(actor, event)
            val store = repositories.requireProject()
            store.lock(eventId)
            if (sponsorId == null) {
                store.remove(eventId, SPONSOR, participantId).awaitSingle()
            } else {
                validateMembers(event, setOf(participantId, sponsorId))
                val sponsors = store.readAll<Sponsorship>(eventId, SPONSOR).associate {
                    Uuid.parse(it.participantId) to Uuid.parse(it.sponsorId)
                } + (participantId to sponsorId)
                responsibleParticipant(participantId, sponsors)
                store.write(eventId, SPONSOR, participantId, Sponsorship(participantId.toString(), sponsorId.toString()))
            }
            settlements.appendIfFixed(repositories, event)
        }
    }

    fun chat(sessionId: String, eventId: Uuid): Mono<List<FeedEntry>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            access.requireEventReaderAsync(repositories, actor, event).awaitSingle()
            val store = repositories.requireProject()
            val visibleDocuments = store.readAll<Document>(eventId, DOCUMENT).filter { it.visibleTo(actor) && it.complete }.map { it.id }.toSet()
            store.readAll<FeedEntry>(eventId, FEED)
                .filter { it.type != "DOCUMENT" || it.referenceId in visibleDocuments }
                .sortedWith(compareBy({ Instant.parse(it.at) }, { it.id }))
        }
    }

    fun message(sessionId: String, eventId: Uuid, text: String, clientId: Uuid?): Mono<FeedEntry> = transactions.transaction { repositories ->
        mono {
            requireProjectText(text, 4000, "Message")
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId)
            access.requireEventEditor(actor, event)
            val store = repositories.requireProject()
            val id = clientId ?: Uuid.random()
            if (clientId != null) {
                store.lock(eventId)
                val existing = store.read<FeedEntry>(eventId, FEED, id)
                if (existing != null) {
                    if (existing.type != "MESSAGE" || existing.authorId != actor.getParticipantId().toString() || existing.text != text) {
                        throw ConflictFailure("This message id has already been used.")
                    }
                    return@mono existing
                }
            }
            FeedEntry(id.toString(), "MESSAGE", actor.getParticipantId().toString(), Instant.now().toString(), text = text)
                .also { feed.add(store, eventId, it) }
        }
    }
}

fun validateMembers(event: Event, members: Set<Uuid>) {
    if (members.isEmpty() || !event.getParticipantIds().containsAll(members)) {
        throw ValidationFailure("Participants must be active members of the event.")
    }
}

fun requireProjectText(value: String, max: Int, label: String) {
    if (value.isBlank() || value.length > max) throw ValidationFailure("$label must contain between 1 and $max characters.")
}
