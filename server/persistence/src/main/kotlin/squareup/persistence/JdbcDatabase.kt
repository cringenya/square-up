package squareup.persistence

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection

class JdbcDatabase(config: DatabaseConfig) : AutoCloseable {
    val enableProjectWorkflows = DatabaseMigrations.apply(config)
    private val dataSource: HikariDataSource

    init {
        val poolConfig = HikariConfig().apply {
            jdbcUrl = config.jdbcUrl
            username = config.username
            password = config.password
            maximumPoolSize = config.maximumPoolSize
            connectionTimeout = config.connectionTimeoutMillis
        }
        dataSource = HikariDataSource(poolConfig)
    }

    fun <T> transaction(block: (Connection) -> T): T = dataSource.connection.use { connection ->
        connection.autoCommit = false
        try {
            val result = block(connection)
            connection.commit()
            result
        } catch (failure: Throwable) {
            try {
                connection.rollback()
            } catch (rollbackFailure: Throwable) {
                failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
    }

    override fun close() {
        dataSource.close()
    }
}
