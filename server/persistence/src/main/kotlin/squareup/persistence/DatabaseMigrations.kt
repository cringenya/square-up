package squareup.persistence

import org.flywaydb.core.Flyway
import squareup.persistence.DatabaseConfig.Companion.CURRENT_MIGRATIONS
import squareup.persistence.DatabaseConfig.Companion.LEGACY_MIGRATIONS

object DatabaseMigrations {
    private const val WORKFLOW_MIGRATIONS = "classpath:db/workflows"
    private const val LEGACY_INITIAL_SCRIPT = "V1__initial_schema.sql"

    fun apply(config: DatabaseConfig): Boolean {
        val locations = config.migrationLocations
        val enablesWorkflows = locations.any { it == CURRENT_MIGRATIONS || it == LEGACY_MIGRATIONS || it == WORKFLOW_MIGRATIONS }
        val migrationLocations = if (enablesWorkflows) (locations + WORKFLOW_MIGRATIONS).distinct() else locations
        val migrations = flyway(config, migrationLocations)
        val hasLegacyHistory = config.detectLegacyMigrations &&
            CURRENT_MIGRATIONS in locations &&
            migrations.info().applied().any { it.version?.version == "1" && it.script == LEGACY_INITIAL_SCRIPT }

        val selected = if (hasLegacyHistory) {
            flyway(config, migrationLocations.map { if (it == CURRENT_MIGRATIONS) LEGACY_MIGRATIONS else it })
        } else {
            migrations
        }
        selected.migrate()
        return enablesWorkflows
    }

    private fun flyway(config: DatabaseConfig, locations: List<String>): Flyway = Flyway.configure()
        .dataSource(config.jdbcUrl, config.username, config.password)
        .locations(*locations.toTypedArray())
        .failOnMissingLocations(true)
        .validateMigrationNaming(true)
        .cleanDisabled(true)
        .load()
}
