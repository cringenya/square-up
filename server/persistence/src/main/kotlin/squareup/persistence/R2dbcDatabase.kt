package squareup.persistence

import io.r2dbc.postgresql.PostgresqlConnectionFactoryProvider
import io.r2dbc.postgresql.client.SSLMode
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionFactoryOptions
import io.r2dbc.spi.IsolationLevel
import io.r2dbc.spi.R2dbcException
import reactor.core.publisher.Mono
import squareup.application.exception.ConcurrentTransactionFailure
import squareup.application.exception.ConflictFailure
import squareup.application.exception.DependencyTimeoutFailure
import squareup.application.exception.DependencyUnavailableFailure
import squareup.application.exception.StorageFailure
import squareup.application.exception.ValidationFailure
import squareup.application.repository.ReactiveRepositories
import squareup.application.transaction.ReactiveTransactionManager
import squareup.persistence.repository.R2dbcRepositories
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger

class R2dbcDatabase(config: DatabaseConfig) :
    ReactiveTransactionManager,
    AutoCloseable {
    private val enableProjectWorkflows = DatabaseMigrations.apply(config)
    private val connectionFactory: ConnectionFactory
    private val closed = AtomicBoolean(false)

    init {
        val address = URI(config.jdbcUrl.removePrefix("jdbc:"))
        val options = ConnectionFactoryOptions.builder()
            .option(ConnectionFactoryOptions.DRIVER, "postgresql")
            .option(ConnectionFactoryOptions.HOST, requireNotNull(address.host))
            .option(ConnectionFactoryOptions.PORT, if (address.port < 0) 5432 else address.port)
            .option(ConnectionFactoryOptions.DATABASE, address.path.removePrefix("/"))
            .option(ConnectionFactoryOptions.USER, config.username)
            .option(ConnectionFactoryOptions.PASSWORD, config.password)
            .option(ConnectionFactoryOptions.CONNECT_TIMEOUT, Duration.ofMillis(config.connectionTimeoutMillis))
            .option(PostgresqlConnectionFactoryProvider.LOCK_WAIT_TIMEOUT, Duration.ofSeconds(4))
            .option(PostgresqlConnectionFactoryProvider.STATEMENT_TIMEOUT, Duration.ofSeconds(8))
        for (parameter in address.rawQuery?.split('&').orEmpty()) {
            val name = URLDecoder.decode(parameter.substringBefore('='), StandardCharsets.UTF_8)
            val value = URLDecoder.decode(parameter.substringAfter('=', ""), StandardCharsets.UTF_8)
            when (name.lowercase()) {
                "user", "password" -> {}
                "sslmode" -> options.option(PostgresqlConnectionFactoryProvider.SSL_MODE, SSLMode.fromValue(value))
                "sslrootcert" -> options.option(PostgresqlConnectionFactoryProvider.SSL_ROOT_CERT, value)
                "sslcert" -> options.option(PostgresqlConnectionFactoryProvider.SSL_CERT, value)
                "sslkey" -> options.option(PostgresqlConnectionFactoryProvider.SSL_KEY, value)
                "currentschema" -> options.option(PostgresqlConnectionFactoryProvider.CURRENT_SCHEMA, value)
                else -> throw IllegalArgumentException("Unsupported JDBC URL parameter for R2DBC: $name")
            }
        }
        connectionFactory = ConnectionFactories.get(options.build())
    }

    override fun <T : Any> transaction(block: (ReactiveRepositories) -> Mono<T>): Mono<T> = Mono.defer {
        check(!closed.get()) { "Database is closed." }
        Mono.usingWhen(
            Mono.from(connectionFactory.create()),
            { connection ->
                Mono.from(connection.setTransactionIsolationLevel(IsolationLevel.SERIALIZABLE))
                    .then(Mono.from(connection.beginTransaction()))
                    .then(Mono.defer { block(R2dbcRepositories(R2dbcOperations(connection), enableProjectWorkflows)) })
                    .flatMap { result -> Mono.from(connection.commitTransaction()).thenReturn(result) }
            },
            { connection -> Mono.from(connection.close()) },
            { connection, _ -> Mono.from(connection.rollbackTransaction()).onErrorComplete().then(Mono.from(connection.close())) },
            { connection -> Mono.from(connection.rollbackTransaction()).onErrorComplete().then(Mono.from(connection.close())) },
        ).onErrorMap(R2dbcException::class.java, ::mapFailure)
    }

    fun checkHealth(): Mono<Unit> = Mono.defer {
        check(!closed.get()) { "Database is closed." }
        Mono.usingWhen(
            Mono.from(connectionFactory.create()),
            { connection -> R2dbcOperations(connection).queryOne("SELECT 1 AS ready").map { _ -> } },
            { connection -> Mono.from(connection.close()) },
        ).onErrorMap(R2dbcException::class.java, ::mapFailure)
    }

    override fun close() {
        closed.set(true)
    }

    private fun mapFailure(failure: R2dbcException): Throwable = when (failure.sqlState.orEmpty()) {
        "40001", "40P01" -> ConcurrentTransactionFailure()
        "55P03" -> ConflictFailure("Concurrent transaction conflict.")
        "23505" -> ConflictFailure("Value is already in use.")
        "23503" -> ConflictFailure("Object is still referenced or a reference is missing.")
        "23514", "23502" -> ValidationFailure("Stored data violates a constraint.")
        "57014" -> DependencyTimeoutFailure("Database statement timed out.")
        "08000", "08001", "08003", "08004", "08006", "57P01" -> DependencyUnavailableFailure("Database is unavailable.")
        else -> {
            Logger.getLogger(R2dbcDatabase::class.java.name).log(Level.SEVERE, "Storage transaction failed.", failure)
            StorageFailure()
        }
    }
}
