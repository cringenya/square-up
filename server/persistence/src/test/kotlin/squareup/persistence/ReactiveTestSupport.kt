package squareup.persistence

import reactor.core.publisher.Mono

fun <T : Any> Mono<T>.value(): T = requireNotNull(block())
