package squareup.bootstrap

import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import squareup.api.ApiServices
import squareup.application.account.AccountService
import squareup.application.account.AdminAccount
import squareup.application.event.EventService
import squareup.application.exception.StorageFailure
import squareup.application.expense.ExpenseService
import squareup.application.participant.ParticipantService
import squareup.application.project.CollaborationService
import squareup.application.project.DocumentService
import squareup.application.project.FeedWriter
import squareup.application.project.SettlementWorkflow
import squareup.application.security.AccessPolicy
import squareup.application.security.Pbkdf2PasswordHasher
import squareup.application.security.SessionManager
import squareup.application.user.UserService
import squareup.infrastructure.GrpcTransferPlanner
import squareup.infrastructure.KafkaFeedWorker
import squareup.persistence.DatabaseConfig
import squareup.persistence.JdbcDatabase
import squareup.persistence.JdbcReactiveTransactionManager
import squareup.persistence.R2dbcDatabase
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

enum class StorageMode { R2DBC, JDBC }

class ServerRuntime(
    databaseConfig: DatabaseConfig,
    admin: AdminAccount?,
    sessionLifetime: Duration = Duration.ofHours(1),
    storageMode: StorageMode = StorageMode.R2DBC,
    settlementTarget: String? = null,
    kafkaBootstrap: String? = null,
) : AutoCloseable {
    val sessions = SessionManager(sessionLifetime)
    private val database = when (storageMode) {
        StorageMode.R2DBC -> R2dbcDatabase(databaseConfig)
        StorageMode.JDBC -> JdbcDatabase(databaseConfig)
    }
    private val closed = AtomicBoolean(false)
    private val grpc = settlementTarget?.let { GrpcTransferPlanner(it) }
    private val feedWorker = java.util.concurrent.atomic.AtomicReference<KafkaFeedWorker>()
    val services: ApiServices

    init {
        try {
            val transactions = when (val database = database) {
                is R2dbcDatabase -> database
                is JdbcDatabase -> JdbcReactiveTransactionManager(database)
                else -> error("Unknown database implementation.")
            }
            val passwords = Pbkdf2PasswordHasher()
            val access = AccessPolicy(sessions)
            val planner = grpc
            val settlements = if (planner != null) SettlementWorkflow(transactions, access, planner) else SettlementWorkflow(transactions, access)
            val feed = FeedWriter(kafkaBootstrap != null)
            services = ApiServices(
                AccountService(transactions, passwords, sessions),
                UserService(transactions, passwords, sessions, access),
                ParticipantService(transactions, access),
                EventService(transactions, access),
                ExpenseService(transactions, access, feed, settlements),
                settlements,
                CollaborationService(transactions, access, feed, settlements),
                DocumentService(transactions, access, feed),
            )
            services.accounts.bootstrapAdmin(admin).block(Duration.ofSeconds(10))
            if (kafkaBootstrap != null) feedWorker.set(KafkaFeedWorker(transactions, kafkaBootstrap))
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun checkHealth(): Mono<Unit> = when (val database = database) {
        is R2dbcDatabase -> database.checkHealth()
        is JdbcDatabase -> Mono.fromCallable {
            database.transaction { connection ->
                if (!connection.isValid(2)) throw StorageFailure()
            }
        }.subscribeOn(Schedulers.boundedElastic())
        else -> error("Unknown database implementation.")
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try {
                feedWorker.getAndSet(null)?.close()
            } finally {
                try {
                    grpc?.close()
                } finally {
                    database.close()
                }
            }
        }
    }
}
