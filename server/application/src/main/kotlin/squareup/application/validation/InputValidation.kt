package squareup.application.validation

import squareup.application.exception.ValidationFailure

fun <T> validateInput(block: () -> T): T = try {
    block()
} catch (failure: IllegalArgumentException) {
    throw ValidationFailure(failure.message ?: "Invalid input.")
}
