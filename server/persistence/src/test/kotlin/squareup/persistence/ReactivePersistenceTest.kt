package squareup.persistence

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import kotlinx.coroutines.withTimeout
import squareup.application.exception.ConflictFailure
import squareup.application.repository.ReactiveRepositories
import squareup.application.transaction.ReactiveTransactionManager
import squareup.domain.event.Event
import squareup.domain.expense.Expense
import squareup.domain.money.Money
import squareup.domain.user.Participant
import squareup.domain.user.User
import squareup.domain.user.UserRole
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid

class ReactivePersistenceTest {
    @Test
    fun `saves updated user instances and rejects unrelated ones in both modes`() = withModes { transactions ->
        createFixture(transactions)
        val userId = transactions.transaction { repositories ->
            mono {
                val original = assertNotNull(repositories.users.findByLogin("original").awaitSingleOrNull())
                val updated = original.update(login = "changed").changeRole(UserRole.ADMIN)
                repositories.users.save(updated).awaitSingle()
                assertSame(updated, repositories.users.findById(original.getId()).awaitSingle())
                assertEquals("original", original.getLogin())
                assertEquals(UserRole.USER, original.getRole())
                updated.getId()
            }
        }.value()
        transactions.transaction { repositories ->
            mono {
                val saved = assertNotNull(repositories.users.findById(userId).awaitSingleOrNull())
                assertEquals("changed", saved.getLogin())
                assertEquals(UserRole.ADMIN, saved.getRole())
            }
        }.value()
        assertFailsWith<IllegalStateException> {
            transactions.transaction { repositories ->
                mono {
                    val saved = assertNotNull(repositories.users.findById(userId).awaitSingleOrNull())
                    val participant = assertNotNull(repositories.participants.findById(saved.getParticipantId()).awaitSingleOrNull())
                    val unrelated = User.Builder().restore(
                        saved.getEmail(),
                        saved.getLogin(),
                        saved.getPasswordHash(),
                        participant,
                        userId,
                        saved.getRole(),
                    )
                    repositories.users.save(unrelated).awaitSingle()
                }
            }.value()
        }
    }

    @Test
    fun `accepts JDBC URL credentials and SSL mode for R2DBC`() {
        EmbeddedPostgres.start().use { postgres ->
            val url = postgres.getJdbcUrl("postgres", "postgres") + "&sslmode=disable"
            val config = DatabaseConfig(url, "postgres", "", listOf("classpath:db/migration"))
            R2dbcDatabase(config).use { assertEquals(Unit, it.checkHealth().value()) }
        }
    }

    @Test
    fun `saves and reads expense and shares in both modes`() = withModes { transactions ->
        val ids = createFixture(transactions)
        val saved = transactions.transaction { repositories ->
            mono {
                val event = assertNotNull(repositories.events.findById(ids.eventId).awaitSingleOrNull())
                val author = assertNotNull(repositories.participants.findById(ids.participantId).awaitSingleOrNull())
                val expense = Expense.Builder().withName("Lunch").withAmount(Money(101u)).withAuthor(author)
                    .withPayer(author).withDebtors(setOf(author)).withEvent(event).build()
                repositories.expenses.save(expense).awaitSingle()
                expense.getId()
            }
        }.value()
        val restored = transactions.transaction { repositories ->
            mono {
                assertNotNull(repositories.expenses.findById(saved).awaitSingleOrNull())
            }
        }.value()
        assertEquals(ids.eventId, restored.getEventId())
        assertEquals(mapOf(ids.participantId to Money(101u)), restored.getShares())
    }

    @Test
    fun `rolls back expense and shares in both modes`() = withModes { transactions ->
        val ids = createFixture(transactions)
        val expenseId = Uuid.random()
        assertFailsWith<IllegalStateException> {
            transactions.transaction<Unit> { repositories ->
                mono {
                    val event = assertNotNull(repositories.events.findById(ids.eventId).awaitSingleOrNull())
                    val author = assertNotNull(repositories.participants.findById(ids.participantId).awaitSingleOrNull())
                    val expense = Expense.Builder().restore(
                        "Lunch",
                        Money(101u),
                        author,
                        setOf(author),
                        author,
                        event,
                        mapOf(ids.participantId to Money(101u)),
                        expenseId,
                    )
                    repositories.expenses.save(expense).awaitSingle()
                    throw IllegalStateException("Cancel scenario")
                }
            }.value()
        }
        transactions.transaction { repositories ->
            mono {
                assertNull(repositories.expenses.findById(expenseId).awaitSingleOrNull())
                assertTrue(repositories.expenses.findByEventId(ids.eventId).awaitSingle().isEmpty())
            }
        }.value()
    }

    @Test
    fun `maps duplicate login to conflict and rolls back in both modes`() = withModes { transactions ->
        createFixture(transactions)
        assertFailsWith<ConflictFailure> {
            transactions.transaction { repositories ->
                mono {
                    val participant = Participant.build("Other", "Person")
                    val user = User.Builder().withParticipant(participant).withEmail("other@example.test")
                        .withLogin("original").withPassword("test-hash").build()
                    repositories.participants.save(participant).awaitSingle()
                    repositories.users.save(user).awaitSingle()
                }
            }.value()
        }
        transactions.transaction { repositories ->
            mono {
                assertEquals(1, repositories.participants.findAll().awaitSingle().size)
                assertEquals(1, repositories.users.findAll().awaitSingle().size)
            }
        }.value()
    }

    @Test
    fun `serializable updates reject one concurrent writer in both modes`() = withModes { transactions ->
        val ids = createFixture(transactions)
        val waiting = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        val first = transactions.transaction { repositories ->
            mono {
                changeParticipant(repositories, ids.participantId, "First", waiting, release).awaitSingle()
            }
        }.toFuture()
        val second = transactions.transaction { repositories ->
            mono {
                changeParticipant(repositories, ids.participantId, "Second", waiting, release).awaitSingle()
            }
        }.toFuture()
        val results = listOf(first, second).map { future ->
            runCatching { future.get(20, TimeUnit.SECONDS) }
        }
        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, results.count { it.exceptionOrNull() is ExecutionException && it.exceptionOrNull()?.cause is ConflictFailure })
        val saved = transactions.transaction { repositories ->
            mono {
                assertNotNull(repositories.participants.findById(ids.participantId).awaitSingleOrNull()).getFirstName()
            }
        }.value()
        assertTrue(saved == "First" || saved == "Second")
    }

    private fun changeParticipant(
        repositories: ReactiveRepositories,
        id: Uuid,
        name: String,
        waiting: AtomicInteger,
        release: CompletableDeferred<Unit>,
    ) = mono {
        val participant = assertNotNull(repositories.participants.findById(id).awaitSingleOrNull())
        if (waiting.incrementAndGet() == 2) release.complete(Unit)
        withTimeout(10_000.milliseconds) { release.await() }
        repositories.participants.save(participant.updateName(firstName = name)).awaitSingle()
    }

    private fun createFixture(transactions: ReactiveTransactionManager): Ids = transactions.transaction { repositories ->
        mono {
            val originalParticipant = Participant.build("Original", "Person")
            val user = User.Builder().withParticipant(originalParticipant).withEmail("original@example.test")
                .withLogin("original").withPassword("test-hash").build()
            val participant = user.getParticipant()
            repositories.participants.save(participant).awaitSingle()
            repositories.users.save(user).awaitSingle()
            val event = Event.Builder().withName("Trip").withParticipants(setOf(participant)).build()
            repositories.events.save(event).awaitSingle()
            Ids(participant.getParticipantId(), event.getId())
        }
    }.value()

    private fun withModes(block: (ReactiveTransactionManager) -> Unit) {
        for (mode in listOf("R2DBC", "JDBC")) {
            EmbeddedPostgres.start().use { postgres ->
                val config = DatabaseConfig(
                    postgres.getJdbcUrl("postgres", "postgres"),
                    "postgres",
                    "",
                    listOf("classpath:db/migration"),
                    maximumPoolSize = 2,
                )
                if (mode == "R2DBC") {
                    R2dbcDatabase(config).use(block)
                } else {
                    JdbcDatabase(config).use { database -> block(JdbcReactiveTransactionManager(database)) }
                }
            }
        }
    }

    private data class Ids(val participantId: Uuid, val eventId: Uuid)
}
