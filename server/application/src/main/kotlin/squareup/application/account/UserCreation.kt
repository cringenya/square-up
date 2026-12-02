package squareup.application.account

import squareup.application.exception.ConflictFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.repository.ReactiveRepositories
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.security.PasswordHasher
import squareup.application.validation.validateInput
import squareup.domain.user.User
import squareup.domain.user.UserRole

fun createUser(repositories: ReactiveRepositories, registration: Registration, role: UserRole, passwords: PasswordHasher): Mono<User> = mono {
    val participant = repositories.participants.findById(registration.participantId).awaitSingleOrNull()
        ?: throw NotFoundFailure("Participant was not found.")
    if (participant.hasUserId()) throw ConflictFailure("Participant is already linked to a user.")
    if (repositories.users.findByLogin(registration.login.trim()).awaitSingleOrNull() != null) throw ConflictFailure("Login is already in use.")
    val user = validateInput {
        User.Builder().withParticipant(participant).withEmail(registration.email).withLogin(registration.login)
            .withPassword(passwords.hash(registration.password)).withRole(role).build()
    }
    repositories.participants.save(user.getParticipant()).awaitSingle()
    repositories.users.save(user).awaitSingle()
    user
}
