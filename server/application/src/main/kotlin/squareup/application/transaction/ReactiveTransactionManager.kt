package squareup.application.transaction

import reactor.core.publisher.Mono
import reactor.util.retry.Retry
import squareup.application.exception.ConcurrentTransactionFailure
import squareup.application.repository.ReactiveRepositories
import java.time.Duration

interface ReactiveTransactionManager {
    fun <T : Any> transaction(block: (ReactiveRepositories) -> Mono<T>): Mono<T>
}

internal fun <T : Any> ReactiveTransactionManager.retryingTransaction(block: (ReactiveRepositories) -> Mono<T>): Mono<T> = Mono.defer { transaction(block) }
    .retryWhen(
        Retry.backoff(2, Duration.ofMillis(30))
            .filter { it is ConcurrentTransactionFailure }
            .onRetryExhaustedThrow { _, signal -> signal.failure() },
    )
