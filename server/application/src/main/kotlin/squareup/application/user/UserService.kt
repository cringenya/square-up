package squareup.application.user

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import kotlinx.coroutines.sync.withLock
import reactor.core.publisher.Mono
import squareup.application.account.Registration
import squareup.application.account.createUser
import squareup.application.exception.ConflictFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.exception.StorageFailure
import squareup.application.repository.ReactiveRepositories
import squareup.application.security.AccessPolicy
import squareup.application.security.PasswordHasher
import squareup.application.security.SessionManager
import squareup.application.transaction.ReactiveTransactionManager
import squareup.application.validation.validateInput
import squareup.domain.user.User
import squareup.domain.user.UserRole
import kotlin.uuid.Uuid

class UserService(
    private val transactions: ReactiveTransactionManager,
    private val passwords: PasswordHasher,
    private val sessions: SessionManager,
    private val access: AccessPolicy,
) {
    fun current(sessionId: String): Mono<UserProfile> = transactions.transaction { repositories ->
        mono {
            UserProfile.from(access.requireUserAsync(repositories, sessionId).awaitSingle())
        }
    }

    fun findById(sessionId: String, userId: Uuid): Mono<UserProfile> = transactions.transaction { repositories ->
        mono {
            access.requireSelfOrAdminAsync(repositories, sessionId, userId).awaitSingle()
            UserProfile.from(requireUser(repositories, userId).awaitSingle())
        }
    }

    fun findAll(sessionId: String): Mono<List<UserProfile>> = transactions.transaction { repositories ->
        mono {
            access.requireAdminAsync(repositories, sessionId).awaitSingle()
            repositories.users.findAll().awaitSingle().map(UserProfile::from)
        }
    }

    fun create(sessionId: String, registration: Registration, role: UserRole = UserRole.USER): Mono<UserProfile> = transactions.transaction { repositories ->
        mono {
            access.requireAdminAsync(repositories, sessionId).awaitSingle()
            UserProfile.from(createUser(repositories, registration, role, passwords).awaitSingle())
        }
    }

    fun update(sessionId: String, userId: Uuid, update: UserUpdate): Mono<UserProfile> = mono {
        sessions.asyncLock.withLock {
            val updated = transactions.transaction { repositories ->
                mono {
                    access.requireSelfOrAdminAsync(repositories, sessionId, userId).awaitSingle()
                    val user = requireUser(repositories, userId).awaitSingle()
                    val login = update.login?.trim() ?: user.getLogin()
                    val otherUser = repositories.users.findByLogin(login).awaitSingleOrNull()
                    if (otherUser != null && otherUser.getId() != userId) throw ConflictFailure("Login is already in use.")
                    val updatedUser = validateInput {
                        val passwordHash = update.password?.let(passwords::hash) ?: user.getPasswordHash()
                        user.update(update.firstName ?: user.getFirstName(), update.lastName ?: user.getLastName(), login, passwordHash)
                    }
                    repositories.participants.save(updatedUser.getParticipant()).awaitSingle()
                    repositories.users.save(updatedUser).awaitSingle()
                    UserProfile.from(updatedUser)
                }
            }.awaitSingle()
            if (update.password != null) sessions.removeByUserId(userId)
            updated
        }
    }

    fun changeRole(sessionId: String, userId: Uuid, role: UserRole): Mono<UserProfile> = mono {
        sessions.asyncLock.withLock {
            var changed = false
            val updated = transactions.transaction { repositories ->
                mono {
                    access.requireAdminAsync(repositories, sessionId).awaitSingle()
                    val user = requireUser(repositories, userId).awaitSingle()
                    if (user.getRole() != role) {
                        if (user.getRole() == UserRole.ADMIN) requireAnotherAdmin(repositories, userId).awaitSingle()
                        val updatedUser = user.changeRole(role)
                        repositories.users.save(updatedUser).awaitSingle()
                        changed = true
                        UserProfile.from(updatedUser)
                    } else {
                        UserProfile.from(user)
                    }
                }
            }.awaitSingle()
            if (changed) sessions.removeByUserId(userId)
            updated
        }
    }

    fun delete(sessionId: String, userId: Uuid): Mono<Unit> = mono {
        sessions.asyncLock.withLock {
            transactions.transaction { repositories ->
                mono {
                    access.requireAdminAsync(repositories, sessionId).awaitSingle()
                    val user = requireUser(repositories, userId).awaitSingle()
                    if (user.getRole() == UserRole.ADMIN) requireAnotherAdmin(repositories, userId).awaitSingle()
                    requireRegisteredParticipantsAfterDeletion(repositories, user).awaitSingle()
                    if (!repositories.users.delete(userId).awaitSingle()) throw NotFoundFailure("User was not found.")
                }
            }.awaitSingle()
            sessions.removeByUserId(userId)
        }
    }

    private fun requireUser(repositories: ReactiveRepositories, userId: Uuid): Mono<User> = repositories.users.findById(userId).switchIfEmpty(Mono.error(NotFoundFailure("User was not found.")))

    private fun requireAnotherAdmin(repositories: ReactiveRepositories, userId: Uuid): Mono<Unit> = repositories.users.findAll().map { users ->
        if (users.none { it.getId() != userId && it.getRole() == UserRole.ADMIN }) {
            throw ConflictFailure("At least one admin must remain.")
        }
    }

    private fun requireRegisteredParticipantsAfterDeletion(repositories: ReactiveRepositories, user: User): Mono<Unit> = mono {
        val participantId = user.getParticipantId()
        val participant = repositories.participants.findById(participantId).awaitSingleOrNull() ?: throw StorageFailure()
        for (eventId in participant.getEventIds()) {
            val event = repositories.events.findById(eventId).awaitSingleOrNull() ?: throw StorageFailure()
            if (event.hasParticipant(participantId) && !hasAnotherRegistered(repositories, event.getParticipantIds(), participantId).awaitSingle()) {
                throw ConflictFailure("Event must retain a registered participant.")
            }
        }
        for (expenseId in participant.getExpenseIds()) {
            val expense = repositories.expenses.findById(expenseId).awaitSingleOrNull() ?: throw StorageFailure()
            if (!hasAnotherRegistered(repositories, expense.getParticipantIds(), participantId).awaitSingle()) {
                throw ConflictFailure("Expense must retain a registered author, payer or debtor.")
            }
        }
    }

    private fun hasAnotherRegistered(repositories: ReactiveRepositories, participantIds: Set<Uuid>, excluded: Uuid): Mono<Boolean> = mono {
        var found = false
        for (id in participantIds) {
            if (id != excluded && (repositories.participants.findById(id).awaitSingleOrNull() ?: throw StorageFailure()).hasUserId()) {
                found = true
                break
            }
        }
        found
    }
}
