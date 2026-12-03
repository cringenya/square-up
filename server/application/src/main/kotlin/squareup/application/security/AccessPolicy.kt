package squareup.application.security

import reactor.core.publisher.Mono
import squareup.application.exception.AccessDeniedFailure
import squareup.application.exception.AuthenticationFailure
import squareup.application.exception.StorageFailure
import squareup.application.repository.ReactiveRepositories
import squareup.domain.event.Event
import squareup.domain.user.User
import squareup.domain.user.UserRole
import kotlin.uuid.Uuid

class AccessPolicy(private val sessions: SessionManager) {
    fun requireUserAsync(repositories: ReactiveRepositories, sessionId: String): Mono<User> = Mono.defer {
        val userId = sessions.findUserId(sessionId) ?: throw AuthenticationFailure()
        repositories.users.findById(userId).switchIfEmpty(Mono.error(AuthenticationFailure()))
    }

    fun requireAdminAsync(repositories: ReactiveRepositories, sessionId: String): Mono<User> = requireUserAsync(repositories, sessionId).map { actor ->
        if (actor.getRole() != UserRole.ADMIN) throw AccessDeniedFailure()
        actor
    }

    fun requireSelfOrAdminAsync(repositories: ReactiveRepositories, sessionId: String, userId: Uuid): Mono<User> = requireUserAsync(repositories, sessionId).map { actor ->
        if (actor.getId() != userId && actor.getRole() != UserRole.ADMIN) throw AccessDeniedFailure()
        actor
    }

    fun requireEventReaderAsync(repositories: ReactiveRepositories, actor: User, event: Event): Mono<Unit> {
        if (actor.getRole() == UserRole.ADMIN || event.hasParticipant(actor.getParticipantId())) return Mono.just(Unit)
        return repositories.participants.findById(actor.getParticipantId())
            .switchIfEmpty(Mono.error(StorageFailure()))
            .map { participant ->
                if (event.getId() !in participant.getEventIds()) throw AccessDeniedFailure()
            }
    }

    fun requireEventEditor(actor: User, event: Event) {
        if (actor.getRole() != UserRole.ADMIN && !event.hasParticipant(actor.getParticipantId())) throw AccessDeniedFailure()
    }
}
