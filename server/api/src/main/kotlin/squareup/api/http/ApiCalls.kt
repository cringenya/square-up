package squareup.api.http

import io.ktor.server.application.ApplicationCall
import squareup.application.exception.ValidationFailure
import squareup.domain.money.Money
import squareup.domain.user.UserRole
import kotlin.uuid.Uuid

fun parseId(value: String): Uuid = try {
    Uuid.parse(value)
} catch (failure: IllegalArgumentException) {
    throw ValidationFailure("UUID must have valid format: " + failure.message)
}

fun ApplicationCall.pathId(name: String): Uuid = parseId(parameters[name] ?: throw ValidationFailure("UUID must be specified."))

fun parseMoney(value: Long): Money {
    if (value < 1 || value > UInt.MAX_VALUE.toLong()) throw ValidationFailure("Amount must be between 1 and 4294967295 kopecks.")
    return Money(value.toUInt())
}

fun parseRole(value: String): UserRole = UserRole.entries.find { it.name == value }
    ?: throw ValidationFailure("Role must be USER or ADMIN.")
