package squareup.application.repository

import squareup.domain.user.User
import kotlin.uuid.Uuid

interface UserRepository {
    fun findById(id: Uuid): User?
    fun findByLogin(login: String): User?
    fun findAll(): List<User>
    fun save(user: User)
    fun delete(id: Uuid): Boolean
}
