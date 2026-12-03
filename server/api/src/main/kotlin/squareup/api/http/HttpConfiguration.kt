package squareup.api.http

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import squareup.application.exception.AccessDeniedFailure
import squareup.application.exception.ApplicationFailure
import squareup.application.exception.AuthenticationFailure
import squareup.application.exception.ConflictFailure
import squareup.application.exception.DependencyTimeoutFailure
import squareup.application.exception.DependencyUnavailableFailure
import squareup.application.exception.NotFoundFailure
import squareup.application.exception.StorageFailure
import squareup.application.exception.ValidationFailure

@Serializable
private data class ErrorResponse(val code: String, val message: String)

fun Application.configureHttp() {
    install(ContentNegotiation) {
        json(Json { encodeDefaults = true })
    }
    install(StatusPages) {
        exception<ApplicationFailure> { call, failure ->
            val status = when (failure) {
                is AuthenticationFailure -> HttpStatusCode.Unauthorized
                is AccessDeniedFailure -> HttpStatusCode.Forbidden
                is NotFoundFailure -> HttpStatusCode.NotFound
                is ConflictFailure -> HttpStatusCode.Conflict
                is ValidationFailure -> HttpStatusCode.BadRequest
                is StorageFailure -> HttpStatusCode.InternalServerError
                is DependencyUnavailableFailure -> HttpStatusCode.ServiceUnavailable
                is DependencyTimeoutFailure -> HttpStatusCode.GatewayTimeout
            }
            call.respondText(errorJson(statusCode(status), failure.message ?: "Cannot complete request."), ContentType.Application.Json, status)
        }
        exception<BadRequestException> { call, _ -> call.respondText(errorJson("INVALID_REQUEST", "Request body or parameters are invalid."), ContentType.Application.Json, HttpStatusCode.BadRequest) }
        exception<UnsupportedMediaTypeException> { call, _ -> call.respondText(errorJson("UNSUPPORTED_MEDIA_TYPE", "Content type must be application/json."), ContentType.Application.Json, HttpStatusCode.UnsupportedMediaType) }
        exception<Exception> { call, failure ->
            if (failure is CancellationException) throw failure
            call.application.log.error("Request failed.", failure)
            call.respondText(errorJson("INTERNAL_ERROR", "Cannot complete request."), ContentType.Application.Json, HttpStatusCode.InternalServerError)
        }
        status(HttpStatusCode.NotFound, HttpStatusCode.MethodNotAllowed, HttpStatusCode.NotAcceptable) { call, status ->
            call.respondText(errorJson(statusCode(status), status.description), ContentType.Application.Json, status)
        }
    }
}

fun errorJson(code: String, message: String): String = Json.encodeToString(ErrorResponse.serializer(), ErrorResponse(code, message))

private fun statusCode(status: HttpStatusCode): String = when (status) {
    HttpStatusCode.BadRequest -> "INVALID_REQUEST"
    HttpStatusCode.Unauthorized -> "UNAUTHENTICATED"
    HttpStatusCode.Forbidden -> "ACCESS_DENIED"
    HttpStatusCode.NotFound -> "NOT_FOUND"
    HttpStatusCode.Conflict -> "CONFLICT"
    HttpStatusCode.MethodNotAllowed -> "METHOD_NOT_ALLOWED"
    HttpStatusCode.NotAcceptable -> "NOT_ACCEPTABLE"
    HttpStatusCode.ServiceUnavailable -> "UNAVAILABLE"
    HttpStatusCode.GatewayTimeout -> "DEPENDENCY_TIMEOUT"
    else -> "INTERNAL_ERROR"
}
