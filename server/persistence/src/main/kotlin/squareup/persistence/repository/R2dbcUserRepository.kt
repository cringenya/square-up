package squareup.persistence.repository

import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import reactor.core.publisher.Mono
import squareup.application.repository.ReactiveUserRepository
import squareup.domain.user.User
import squareup.domain.user.UserRole
import squareup.persistence.DbRow
import squareup.persistence.R2dbcOperations
import kotlin.uuid.Uuid

class R2dbcUserRepository(
    private val sql: R2dbcOperations,
    private val participants: R2dbcParticipantRepository,
) : ReactiveUserRepository {
    private val loaded = mutableMapOf<Uuid, User>()
    private val select = "SELECT id, participant_id, email, login, password_hash, role FROM public.users"

    override fun findById(id: Uuid): Mono<User> = mono {
        loaded[id] ?: sql.queryOne("$select WHERE id = ?", listOf(id)).flatMap(::restore).awaitSingleOrNull()
    }

    override fun findByLogin(login: String): Mono<User> = sql.queryOne("$select WHERE login = ?", listOf(login)).flatMap(::restore)

    override fun findAll(): Mono<List<User>> = mono {
        sql.query("$select ORDER BY id").awaitSingle().map { restore(it).awaitSingle() }
    }

    override fun save(user: User): Mono<Unit> = mono {
        val id = user.getId()
        val cached = loaded[id]
        check(cached == null || user.replaces(cached)) { "Cannot save another instance with an already loaded id." }
        val count = sql.update(
            "INSERT INTO public.users (id, participant_id, email, login, password_hash, role) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO UPDATE SET email = EXCLUDED.email, login = EXCLUDED.login, password_hash = EXCLUDED.password_hash, role = EXCLUDED.role WHERE users.participant_id = EXCLUDED.participant_id",
            listOf(id, user.getParticipantId(), user.getEmail(), user.getLogin(), user.getPasswordHash(), user.getRole().name),
        ).awaitSingle()
        check(count == 1) { "Cannot change user's participant." }
        loaded[id] = user
    }

    override fun delete(id: Uuid): Mono<Boolean> = mono {
        val participant = sql.queryOne("DELETE FROM public.users WHERE id = ? RETURNING participant_id", listOf(id)).awaitSingleOrNull()
        if (participant != null) {
            participants.unlinkLoadedUser(participant.uuid("participant_id"), id)
            loaded.remove(id)
        }
        participant != null
    }

    private fun restore(row: DbRow): Mono<User> = mono {
        val id = row.uuid("id")
        loaded[id] ?: run {
            val participant = checkNotNull(participants.findById(row.uuid("participant_id")).awaitSingleOrNull()) {
                "Cannot restore user with missing participant."
            }
            User.Builder().restore(
                row.string("email"),
                row.string("login"),
                row.string("password_hash"),
                participant,
                id,
                UserRole.valueOf(row.string("role")),
            ).also { loaded[id] = it }
        }
    }
}
