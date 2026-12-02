package squareup.application.transaction

import reactor.core.publisher.Mono
import squareup.application.repository.ReactiveRepositories

interface ReactiveTransactionManager {
    fun <T : Any> transaction(block: (ReactiveRepositories) -> Mono<T>): Mono<T>
}
