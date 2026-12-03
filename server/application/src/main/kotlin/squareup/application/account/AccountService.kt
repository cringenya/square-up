package squareup.application.account

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import kotlinx.coroutines.sync.withLock
import reactor.core.publisher.Mono
import squareup.application.exception.AuthenticationFailure
import squareup.application.exception.ValidationFailure
import squareup.application.security.PasswordHasher
import squareup.application.security.SessionManager
import squareup.application.transaction.ReactiveTransactionManager
import squareup.application.user.UserProfile
import squareup.application.validation.validateInput
import squareup.domain.user.Participant
import squareup.domain.user.UserRole

class AccountService(
    private val transactions: ReactiveTransactionManager,
    private val passwords: PasswordHasher,
    private val sessions: SessionManager,
) {
    fun register(registration: Registration): Mono<UserProfile> = transactions.transaction { repositories ->
        mono {
            UserProfile.from(createUser(repositories, registration, UserRole.USER, passwords).awaitSingle())
        }
    }

    fun login(login: String, password: String): Mono<AccountLogin> = mono {
        sessions.asyncLock.withLock {
            val user = transactions.transaction { repositories ->
                mono {
                    val user = repositories.users.findByLogin(login.trim()).awaitSingleOrNull() ?: throw AuthenticationFailure()
                    if (!passwords.matches(password, user.getPasswordHash())) throw AuthenticationFailure()
                    UserProfile.from(user)
                }
            }.awaitSingle()
            AccountLogin(sessions.create(user.id), user)
        }
    }

    fun logout(sessionId: String) {
        sessions.remove(sessionId)
    }

    fun bootstrapAdmin(account: AdminAccount?): Mono<UserProfile> = transactions.transaction { repositories ->
        mono {
            if (repositories.users.findAll().awaitSingle().isNotEmpty()) {
                Unit
            } else {
                val details = account ?: throw ValidationFailure("Initial admin configuration is required.")
                val participant = validateInput { Participant.build(details.firstName, details.lastName) }
                repositories.participants.save(participant).awaitSingle()
                val registration = Registration(participant.getParticipantId(), details.email, details.login, details.password)
                UserProfile.from(createUser(repositories, registration, UserRole.ADMIN, passwords).awaitSingle())
            }
        }
    }.flatMap { if (it is UserProfile) Mono.just(it) else Mono.empty() }
}
