package squareup.config

import squareup.persistence.DatabaseConfig
import squareup.persistence.DatabaseConfig.Companion.CURRENT_MIGRATIONS
import squareup.persistence.DatabaseConfig.Companion.LEGACY_MIGRATIONS
import java.time.Duration

class ServerConfiguration(
    val database: DatabaseConfig,
    val host: String,
    val port: Int,
    val sessionLifetime: Duration,
    val secureCookies: Boolean,
    val logLevel: String,
) {
    companion object {
        fun fromEnvironment(environment: Map<String, String> = System.getenv()): ServerConfiguration {
            fun required(name: String): String = environment[name]?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("$name must not be blank.")

            val port = (environment["SERVER_PORT"] ?: "8080").toIntOrNull()
            require(port != null && port in 1..65535) { "SERVER_PORT must be between 1 and 65535." }

            val seconds = (environment["SESSION_SECONDS"] ?: "86400").toLongOrNull()
            require(seconds != null && seconds > 0) { "SESSION_SECONDS must be positive." }

            val secure = when (environment["COOKIE_SECURE"] ?: "true") {
                "true" -> true
                "false" -> false
                else -> throw IllegalArgumentException("COOKIE_SECURE must be true or false.")
            }

            val host = environment["SERVER_HOST"] ?: "127.0.0.1"
            require(host.isNotBlank()) { "SERVER_HOST must not be blank." }

            val level = environment["LOG_LEVEL"] ?: "INFO"
            require(level in setOf("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "OFF")) { "LOG_LEVEL must be a supported logging level." }

            val migrationMode = environment["DB_MIGRATIONS"] ?: "auto"
            val migrationLocation = when (migrationMode) {
                "auto", "current" -> CURRENT_MIGRATIONS
                "legacy" -> LEGACY_MIGRATIONS
                else -> throw IllegalArgumentException("DB_MIGRATIONS must be auto, current or legacy.")
            }

            val database = DatabaseConfig(
                required("DB_URL"),
                required("DB_USER"),
                required("DB_PASSWORD"),
                listOf(migrationLocation),
                detectLegacyMigrations = migrationMode == "auto",
            )
            return ServerConfiguration(database, host, port, Duration.ofSeconds(seconds), secure, level)
        }
    }
}
