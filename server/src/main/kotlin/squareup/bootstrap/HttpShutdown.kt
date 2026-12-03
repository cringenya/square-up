package squareup.bootstrap

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.netty.NettyApplicationCall
import io.ktor.server.response.respondText
import squareup.api.http.errorJson
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class HttpShutdown {
    private val lock = Any()
    private val drained = CompletableFuture<Unit>()
    private var accepting = true
    private var active = 0

    fun install(application: Application) {
        application.intercept(ApplicationCallPipeline.Setup) {
            if (admit()) {
                (call as NettyApplicationCall).responseWriteJob.invokeOnCompletion { complete() }
            } else {
                call.respondText(
                    errorJson("UNAVAILABLE", "Server is shutting down."),
                    ContentType.Application.Json,
                    HttpStatusCode.ServiceUnavailable,
                )
                finish()
            }
        }
    }

    fun drain(timeout: Duration): Boolean {
        synchronized(lock) {
            accepting = false
            if (active == 0) drained.complete(Unit)
        }
        return try {
            drained.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
            true
        } catch (_: TimeoutException) {
            false
        }
    }

    private fun admit(): Boolean = synchronized(lock) {
        if (accepting) active++
        accepting
    }

    private fun complete() {
        synchronized(lock) {
            active--
            if (!accepting && active == 0) drained.complete(Unit)
        }
    }
}
