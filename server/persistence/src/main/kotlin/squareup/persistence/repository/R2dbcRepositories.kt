package squareup.persistence.repository

import squareup.application.repository.ReactiveRepositories
import squareup.persistence.R2dbcOperations

class R2dbcRepositories(sql: R2dbcOperations, enableProjectWorkflows: Boolean = true) : ReactiveRepositories {
    override val project = if (enableProjectWorkflows) squareup.persistence.project.SqlProjectStore(sql) else null
    override val participants = R2dbcParticipantRepository(sql)
    override val users = R2dbcUserRepository(sql, participants)
    override val events = R2dbcEventRepository(sql, participants)
    override val expenses = R2dbcExpenseRepository(sql, participants, events)
}
