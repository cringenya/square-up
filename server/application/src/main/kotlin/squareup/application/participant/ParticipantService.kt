package squareup.application.participant

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.exception.AccessDeniedFailure
import squareup.application.exception.ConflictFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.repository.ReactiveRepositories
import squareup.application.security.AccessPolicy
import squareup.application.transaction.ReactiveTransactionManager
import squareup.application.validation.validateInput
import squareup.domain.user.Participant
import squareup.domain.user.UserRole
import kotlin.uuid.Uuid

class ParticipantService(private val transactions: ReactiveTransactionManager, private val access: AccessPolicy) {
    fun findById(sessionId: String, participantId: Uuid): Mono<ParticipantProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            if (actor.getRole() != UserRole.ADMIN && actor.getParticipantId() != participantId) throw AccessDeniedFailure()
            ParticipantProfile.from(requireParticipant(repositories, participantId).awaitSingle())
        }
    }

    fun findAll(sessionId: String): Mono<List<ParticipantProfile>> = transactions.transaction { repositories ->
        mono {
            access.requireAdminAsync(repositories, sessionId).awaitSingle()
            repositories.participants.findAll().awaitSingle().map(ParticipantProfile::from)
        }
    }

    fun create(sessionId: String, firstName: String, lastName: String): Mono<ParticipantProfile> = transactions.transaction { repositories ->
        mono {
            access.requireAdminAsync(repositories, sessionId).awaitSingle()
            val participant = validateInput { Participant.build(firstName, lastName) }
            repositories.participants.save(participant).awaitSingle()
            ParticipantProfile.from(participant)
        }
    }

    fun update(sessionId: String, participantId: Uuid, firstName: String? = null, lastName: String? = null): Mono<ParticipantProfile> = transactions.transaction { repositories ->
        mono {
            val actor = access.requireUserAsync(repositories, sessionId).awaitSingle()
            if (actor.getRole() != UserRole.ADMIN && actor.getParticipantId() != participantId) throw AccessDeniedFailure()
            val participant = requireParticipant(repositories, participantId).awaitSingle()
            val updatedParticipant = validateInput { participant.updateName(firstName ?: participant.getFirstName(), lastName ?: participant.getLastName()) }
            repositories.participants.save(updatedParticipant).awaitSingle()
            ParticipantProfile.from(updatedParticipant)
        }
    }

    fun delete(sessionId: String, participantId: Uuid): Mono<Unit> = transactions.transaction { repositories ->
        mono {
            access.requireAdminAsync(repositories, sessionId).awaitSingle()
            val participant = requireParticipant(repositories, participantId).awaitSingle()
            if (participant.hasUserId() || participant.getEventIds().isNotEmpty() || participant.getExpenseIds().isNotEmpty()) {
                throw ConflictFailure("Participant is still referenced.")
            }
            if (!repositories.participants.delete(participantId).awaitSingle()) throw NotFoundFailure("Participant was not found.")
        }
    }

    private fun requireParticipant(repositories: ReactiveRepositories, participantId: Uuid): Mono<Participant> = repositories.participants.findById(participantId).switchIfEmpty(Mono.error(NotFoundFailure("Participant was not found.")))
}
