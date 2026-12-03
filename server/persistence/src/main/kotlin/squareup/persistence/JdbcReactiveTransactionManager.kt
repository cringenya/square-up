package squareup.persistence

import reactor.core.Exceptions
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import squareup.application.repository.EventRepository
import squareup.application.repository.ExpenseRepository
import squareup.application.repository.ParticipantRepository
import squareup.application.repository.ReactiveEventRepository
import squareup.application.repository.ReactiveExpenseRepository
import squareup.application.repository.ReactiveParticipantRepository
import squareup.application.repository.ReactiveRepositories
import squareup.application.repository.ReactiveUserRepository
import squareup.application.repository.Repositories
import squareup.application.repository.UserRepository
import squareup.application.transaction.ReactiveTransactionManager
import squareup.domain.event.Event
import squareup.domain.expense.Expense
import squareup.domain.user.Participant
import squareup.domain.user.User
import squareup.persistence.project.SqlProjectStore
import squareup.persistence.repository.JdbcRepositories
import kotlin.uuid.Uuid

class JdbcReactiveTransactionManager(database: JdbcDatabase) : ReactiveTransactionManager {
    private val delegate = JdbcTransactionManager(database)
    private val enableProjectWorkflows = database.enableProjectWorkflows

    override fun <T : Any> transaction(block: (ReactiveRepositories) -> Mono<T>): Mono<T> = Mono.fromCallable {
        delegate.transaction { repositories ->
            try {
                checkNotNull(block(JdbcReactiveRepositories(repositories, enableProjectWorkflows)).block()) { "Transaction returned no result." }
            } catch (failure: RuntimeException) {
                throw Exceptions.unwrap(failure)
            }
        }
    }
        .subscribeOn(Schedulers.boundedElastic())
}

private class JdbcReactiveRepositories(repositories: Repositories, enableProjectWorkflows: Boolean) : ReactiveRepositories {
    override val project = (repositories as? JdbcRepositories)?.takeIf { enableProjectWorkflows }?.let {
        SqlProjectStore(JdbcProjectSql(it.sql))
    }

    override val participants = JdbcReactiveParticipantRepository(repositories.participants)
    override val users = JdbcReactiveUserRepository(repositories.users)
    override val events = JdbcReactiveEventRepository(repositories.events)
    override val expenses = JdbcReactiveExpenseRepository(repositories.expenses)
}

private class JdbcReactiveParticipantRepository(private val delegate: ParticipantRepository) : ReactiveParticipantRepository {
    override fun findById(id: Uuid): Mono<Participant> = Mono.fromCallable { delegate.findById(id) }
    override fun findAll(): Mono<List<Participant>> = Mono.fromCallable { delegate.findAll() }
    override fun save(participant: Participant): Mono<Unit> = Mono.fromCallable { delegate.save(participant) }
    override fun delete(id: Uuid): Mono<Boolean> = Mono.fromCallable { delegate.delete(id) }
}

private class JdbcReactiveUserRepository(private val delegate: UserRepository) : ReactiveUserRepository {
    override fun findById(id: Uuid): Mono<User> = Mono.fromCallable { delegate.findById(id) }
    override fun findByLogin(login: String): Mono<User> = Mono.fromCallable { delegate.findByLogin(login) }
    override fun findAll(): Mono<List<User>> = Mono.fromCallable { delegate.findAll() }
    override fun save(user: User): Mono<Unit> = Mono.fromCallable { delegate.save(user) }
    override fun delete(id: Uuid): Mono<Boolean> = Mono.fromCallable { delegate.delete(id) }
}

private class JdbcReactiveEventRepository(private val delegate: EventRepository) : ReactiveEventRepository {
    override fun findById(id: Uuid): Mono<Event> = Mono.fromCallable { delegate.findById(id) }
    override fun findAll(): Mono<List<Event>> = Mono.fromCallable { delegate.findAll() }
    override fun findByParticipantId(participantId: Uuid, activeOnly: Boolean): Mono<List<Event>> = Mono.fromCallable { delegate.findByParticipantId(participantId, activeOnly) }
    override fun save(event: Event): Mono<Unit> = Mono.fromCallable { delegate.save(event) }
    override fun delete(id: Uuid): Mono<Boolean> = Mono.fromCallable { delegate.delete(id) }
}

private class JdbcReactiveExpenseRepository(private val delegate: ExpenseRepository) : ReactiveExpenseRepository {
    override fun findById(id: Uuid): Mono<Expense> = Mono.fromCallable { delegate.findById(id) }
    override fun findAll(): Mono<List<Expense>> = Mono.fromCallable { delegate.findAll() }
    override fun findByEventId(eventId: Uuid): Mono<List<Expense>> = Mono.fromCallable { delegate.findByEventId(eventId) }
    override fun findByParticipantId(participantId: Uuid): Mono<List<Expense>> = Mono.fromCallable { delegate.findByParticipantId(participantId) }
    override fun save(expense: Expense): Mono<Unit> = Mono.fromCallable { delegate.save(expense) }
    override fun delete(id: Uuid): Mono<Boolean> = Mono.fromCallable { delegate.delete(id) }
}

private class JdbcProjectSql(private val jdbc: JdbcOperations) : ProjectSql {
    override fun query(sql: String, values: List<Any?>): Mono<List<DbRow>> = Mono.fromCallable {
        jdbc.query(sql, values) { row ->
            val columns = row.metaData
            DbRow((1..columns.columnCount).associate { index -> columns.getColumnLabel(index) to row.getObject(index) })
        }
    }

    override fun update(sql: String, values: List<Any?>): Mono<Int> = Mono.fromCallable { jdbc.update(sql, values) }
}
