package squareup

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import squareup.api.configureSquareUpApi
import squareup.bootstrap.HttpShutdown
import squareup.bootstrap.ServerRuntime
import squareup.config.ServerConfiguration
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch

fun main() {
    val configuration = ServerConfiguration.fromEnvironment()
    System.setProperty("LOG_LEVEL", configuration.logLevel)
    // Keep signal handling in one hook so Netty stays open during the drain.
    System.setProperty("io.ktor.server.engine.ShutdownHook", "false")
    ServerRuntime(
        configuration.database,
        AdminConfiguration.fromEnvironment(),
        configuration.sessionLifetime,
        settlementTarget = System.getenv("SETTLEMENT_TARGET")?.takeIf { it.isNotBlank() },
        kafkaBootstrap = System.getenv("KAFKA_BOOTSTRAP")?.takeIf { it.isNotBlank() },
    ).use { runtime ->
        val shutdown = HttpShutdown()
        val started = CompletableFuture<Boolean>()
        val stopped = CountDownLatch(1)
        val logger = LoggerFactory.getLogger("squareup.shutdown")
        val server = embeddedServer(Netty, host = configuration.host, port = configuration.port) {
            shutdown.install(this)
            configureSquareUpApi(runtime.services, runtime.sessions, configuration.secureCookies, runtime::checkHealth)
        }
        Runtime.getRuntime().addShutdownHook(
            Thread({
                try {
                    if (started.join()) {
                        try {
                            if (!shutdown.drain(Duration.ofSeconds(12))) {
                                logger.warn("Timed out waiting for active HTTP requests.")
                            }
                        } finally {
                            server.stop(0, 3_000)
                        }
                    }
                } finally {
                    try {
                        runtime.close()
                    } finally {
                        stopped.countDown()
                    }
                }
            }, "squareup-shutdown"),
        )
        try {
            server.start(wait = false)
            started.complete(true)
        } finally {
            started.complete(false)
        }
        stopped.await()
    }
}
