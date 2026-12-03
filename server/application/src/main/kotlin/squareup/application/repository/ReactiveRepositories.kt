package squareup.application.repository

import reactor.core.publisher.Mono
import squareup.domain.event.Event
import squareup.domain.expense.Expense
import squareup.domain.user.Participant
import squareup.domain.user.User
import kotlin.uuid.Uuid

interface ReactiveParticipantRepository {
    fun findById(id: Uuid): Mono<Participant>
    fun findAll(): Mono<List<Participant>>
    fun save(participant: Participant): Mono<Unit>
    fun delete(id: Uuid): Mono<Boolean>
}

interface ReactiveUserRepository {
    fun findById(id: Uuid): Mono<User>
    fun findByLogin(login: String): Mono<User>
    fun findAll(): Mono<List<User>>
    fun save(user: User): Mono<Unit>
    fun delete(id: Uuid): Mono<Boolean>
}

interface ReactiveEventRepository {
    fun findById(id: Uuid): Mono<Event>
    fun findAll(): Mono<List<Event>>
    fun findByParticipantId(participantId: Uuid, activeOnly: Boolean = false): Mono<List<Event>>
    fun save(event: Event): Mono<Unit>
    fun delete(id: Uuid): Mono<Boolean>
}

interface ReactiveExpenseRepository {
    fun findById(id: Uuid): Mono<Expense>
    fun findAll(): Mono<List<Expense>>
    fun findByEventId(eventId: Uuid): Mono<List<Expense>>
    fun findByParticipantId(participantId: Uuid): Mono<List<Expense>>
    fun save(expense: Expense): Mono<Unit>
    fun delete(id: Uuid): Mono<Boolean>
}

interface ReactiveRepositories {
    val project: squareup.application.project.ProjectStore? get() = null

    val participants: ReactiveParticipantRepository
    val users: ReactiveUserRepository
    val events: ReactiveEventRepository
    val expenses: ReactiveExpenseRepository
}
