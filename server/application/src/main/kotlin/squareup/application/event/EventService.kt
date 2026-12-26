package squareup.application.event

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.exception.ConflictFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.participant.ParticipantProfile
import squareup.application.project.ORGANIZER
import squareup.application.project.read
import squareup.application.project.write
import squareup.application.repository.ReactiveRepositories
import squareup.application.security.AccessPolicy
import squareup.application.transaction.ReactiveTransactionManager
import squareup.application.validation.validateInput
import squareup.domain.event.Event
import squareup.domain.event.SettlementCalculator
import squareup.domain.exception.LastRegisteredParticipantException
import squareup.domain.user.Participant
import squareup.domain.user.UserRole
import kotlin.uuid.Uuid

class EventService(
    private val transactions: ReactiveTransactionManager,
    private val access: AccessPolicy,
    private val calculator: SettlementCalculator = SettlementCalculator(),
) {
    fun create(sessionId: String, name: String, participantIds: Set<Uuid> = emptySet()): Mono<EventProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val ids = participantIds.toMutableSet()
            if (actor.getRole() != UserRole.ADMIN) ids.add(actor.getParticipantId())
            val members = ids.mapTo(mutableSetOf()) { requireParticipant(repositories, it).awaitSingle() }
            val event = validateInput { Event.Builder().withName(name).withParticipants(members).build() }
            repositories.events.save(event).awaitSingle()
            repositories.project?.write(event.getId(), ORGANIZER, event.getId(), actor.getParticipantId().toString())
            EventProfile.from(event)
        }
    }

    fun findById(sessionId: String, eventId: Uuid): Mono<EventProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId).awaitSingle()
            access.requireEventReaderAsync(repositories, actor, event).awaitSingle()
            val store = repositories.project
            val historicalNames = store?.formerParticipantNames(eventId)?.awaitSingle().orEmpty().toMutableMap()
            val organizer = store?.read<String>(eventId, ORGANIZER, eventId)?.let(Uuid::parse)
            if (organizer != null && !event.hasParticipant(organizer) && organizer !in historicalNames) {
                repositories.participants.findById(organizer).awaitSingleOrNull()?.let {
                    historicalNames[organizer] = "${it.getFirstName()} ${it.getLastName()}"
                }
            }
            EventProfile.from(event).copy(historicalParticipantNames = historicalNames)
        }
    }

    fun findAll(sessionId: String): Mono<List<EventProfile>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val events = if (actor.getRole() == UserRole.ADMIN) {
                repositories.events.findAll().awaitSingle()
            } else {
                repositories.events.findByParticipantId(actor.getParticipantId()).awaitSingle()
            }
            events.map(EventProfile::from)
        }
    }

    fun update(sessionId: String, eventId: Uuid, name: String): Mono<EventProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId).awaitSingle()
            access.requireEventEditor(actor, event)
            val updatedEvent = validateInput { event.update(name) }
            repositories.events.save(updatedEvent).awaitSingle()
            EventProfile.from(updatedEvent)
        }
    }

    fun addParticipant(sessionId: String, eventId: Uuid, participantId: Uuid): Mono<EventProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId).awaitSingle()
            access.requireEventEditor(actor, event)
            event.addParticipant(requireParticipant(repositories, participantId).awaitSingle())
            repositories.events.save(event).awaitSingle()
            EventProfile.from(event)
        }
    }

    fun createGuest(sessionId: String, eventId: Uuid, firstName: String, lastName: String): Mono<ParticipantProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId).awaitSingle()
            access.requireEventEditor(actor, event)
            val participant = validateInput { Participant.build(firstName, lastName) }
            event.addParticipant(participant)
            repositories.participants.save(participant).awaitSingle()
            repositories.events.save(event).awaitSingle()
            ParticipantProfile.from(participant)
        }
    }

    fun removeParticipant(sessionId: String, eventId: Uuid, participantId: Uuid): Mono<EventProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId).awaitSingle()
            access.requireEventEditor(actor, event)
            val participant = requireParticipant(repositories, participantId).awaitSingle()
            try {
                event.removeParticipant(participant)
            } catch (failure: LastRegisteredParticipantException) {
                throw ConflictFailure("Event must retain a registered participant." + failure.message)
            }
            repositories.events.save(event).awaitSingle()
            EventProfile.from(event)
        }
    }

    fun delete(sessionId: String, eventId: Uuid): Mono<Unit> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId).awaitSingle()
            access.requireEventEditor(actor, event)
            if (event.getExpenseIds().isNotEmpty()) throw ConflictFailure("Event still contains expenses.")
            if (!repositories.events.delete(eventId).awaitSingle()) throw NotFoundFailure("Event was not found.")
        }
    }

    fun settlement(sessionId: String, eventId: Uuid): Mono<Settlement> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId).awaitSingle()
            access.requireEventReaderAsync(repositories, actor, event).awaitSingle()
            val expenses = repositories.expenses.findByEventId(eventId).awaitSingle()
            val balances = calculator.calculateBalances(event, expenses)
            Settlement(eventId, balances, calculator.calculateTransfers(balances))
        }
    }

    fun participants(sessionId: String, eventId: Uuid): Mono<List<EventParticipant>> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            val event = requireEvent(repositories, eventId).awaitSingle()
            access.requireEventReaderAsync(repositories, actor, event).awaitSingle()
            val organizer = repositories.project?.read<String>(eventId, ORGANIZER, eventId)
            event.getParticipantIds().sortedBy { it.toString() }.map { id ->
                val participant = requireParticipant(repositories, id).awaitSingle()
                EventParticipant(id, participant.getFirstName(), participant.getLastName(), participant.hasUserId(), organizer == id.toString())
            }
        }
    }

    private fun requireEvent(repositories: ReactiveRepositories, eventId: Uuid): Mono<Event> = repositories.events.findById(eventId).switchIfEmpty(Mono.error(NotFoundFailure("Event was not found.")))

    private fun requireParticipant(repositories: ReactiveRepositories, participantId: Uuid): Mono<Participant> = repositories.participants.findById(participantId).switchIfEmpty(Mono.error(NotFoundFailure("Participant was not found.")))
}
