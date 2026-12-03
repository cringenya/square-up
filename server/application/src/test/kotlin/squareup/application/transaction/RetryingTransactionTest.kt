package squareup.application.transaction

import reactor.core.publisher.Mono
import squareup.application.exception.ConcurrentTransactionFailure
import squareup.application.exception.ConflictFailure
import squareup.application.repository.ReactiveRepositories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class RetryingTransactionTest {
    @Test
    fun `reopens the transaction after a concurrent database failure`() {
        val manager = FailingTransactions { attempt -> if (attempt == 1) ConcurrentTransactionFailure() else null }
        assertNull(manager.retryingTransaction<Unit> { error("No database is connected.") }.block())
        assertEquals(2, manager.attempts)
    }

    @Test
    fun `limits retries and leaves business conflicts to the caller`() {
        val databaseConflict = ConcurrentTransactionFailure()
        val concurrent = FailingTransactions { databaseConflict }
        val exhausted = assertFailsWith<ConcurrentTransactionFailure> {
            concurrent.retryingTransaction<Unit> { error("No database is connected.") }.block()
        }
        assertSame(databaseConflict, exhausted)
        assertEquals(3, concurrent.attempts)

        val businessConflict = ConflictFailure("Expense version is stale.")
        val stale = FailingTransactions { businessConflict }
        val rejected = assertFailsWith<ConflictFailure> {
            stale.retryingTransaction<Unit> { error("No database is connected.") }.block()
        }
        assertSame(businessConflict, rejected)
        assertEquals(1, stale.attempts)
    }

    private class FailingTransactions(private val failure: (Int) -> ConflictFailure?) : ReactiveTransactionManager {
        var attempts = 0
            private set

        override fun <T : Any> transaction(block: (ReactiveRepositories) -> Mono<T>): Mono<T> {
            val error = failure(++attempts)
            return if (error == null) Mono.empty() else Mono.error(error)
        }
    }
}
