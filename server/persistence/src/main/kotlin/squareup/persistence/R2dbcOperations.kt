package squareup.persistence

import io.r2dbc.spi.Connection
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

interface ProjectSql {
    fun query(sql: String, values: List<Any?> = emptyList()): Mono<List<DbRow>>

    fun update(sql: String, values: List<Any?> = emptyList()): Mono<Int>

    fun queryOne(sql: String, values: List<Any?> = emptyList()): Mono<DbRow> = query(sql, values).flatMap { rows ->
        check(rows.size <= 1) { "Query must return at most one row." }
        Mono.justOrEmpty(rows.firstOrNull())
    }
}

class R2dbcOperations(private val connection: Connection) : ProjectSql {
    override fun query(sql: String, values: List<Any?>): Mono<List<DbRow>> {
        val statement = statement(sql, values)
        return Flux.from(statement.execute())
            .concatMap { result ->
                Flux.from(
                    result.map { row, metadata ->
                        DbRow(metadata.columnMetadatas.associate { column -> column.name to row.get(column.name) })
                    },
                )
            }
            .collectList()
    }

    override fun update(sql: String, values: List<Any?>): Mono<Int> {
        val statement = statement(sql, values)
        return Flux.from(statement.execute())
            .concatMap { result -> Flux.from(result.rowsUpdated) }
            .reduce(0L) { total, count -> total + count }
            .map(Long::toInt)
    }

    private fun statement(sql: String, values: List<Any?>): io.r2dbc.spi.Statement {
        var index = 0
        val prepared = Regex("\\?").replace(sql) { "\$${++index}" }
        check(index == values.size) { "SQL parameter count does not match bindings." }
        val statement = connection.createStatement(prepared)
        values.forEachIndexed { position, value ->
            val actual = when (value) {
                is Uuid -> value.toJavaUuid()
                is ByteArray -> java.nio.ByteBuffer.wrap(value)
                else -> value
            }
            if (actual == null) statement.bindNull(position, Any::class.java) else statement.bind(position, actual)
        }
        return statement
    }
}

class DbRow(private val values: Map<String, Any?>) {
    fun bytes(): ByteArray = when (val value = values.getValue("bytes")) {
        is ByteArray -> value
        is java.nio.ByteBuffer -> value.slice().let { buffer -> ByteArray(buffer.remaining()).also { buffer.get(it) } }
        else -> error("Expected binary document content.")
    }

    fun string(name: String): String = requireNotNull(values[name]) as String
    fun long(name: String): Long = (requireNotNull(values[name]) as Number).toLong()
    fun uuid(name: String): Uuid = (requireNotNull(values[name]) as java.util.UUID).toKotlinUuid()
    fun optionalUuid(name: String): Uuid? = (values[name] as java.util.UUID?)?.toKotlinUuid()
}
