package squareup

import io.grpc.Grpc
import io.grpc.InsecureServerCredentials
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import squareup.api.configureSquareUpApi
import squareup.application.account.AdminAccount
import squareup.bootstrap.ServerRuntime
import squareup.persistence.DatabaseConfig
import squareup.settlement.SettlementRpc
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

class SettlementWorkflowIntegrationTest {
    @Test
    fun `REST persists expenses and fixes transfers through gRPC while outages roll back`() {
        val grpc = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create()).addService(SettlementRpc()).build().start()
        try {
            EmbeddedPostgres.start().use { postgres ->
                val database = DatabaseConfig(postgres.getJdbcUrl("postgres", "postgres"), "postgres", "", listOf("classpath:db/migration"))
                val password = "integration-test-password"
                val admin = AdminAccount("Ada", "Lovelace", "organizer@example.test", "organizer", password)
                ServerRuntime(database, admin, settlementTarget = "127.0.0.1:${grpc.port}").use { runtime ->
                    testApplication {
                        application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                        val client = createClient { install(HttpCookies) }
                        val organizer = client.call(HttpMethod.Post, "/auth/login", """{"login":"organizer","password":"$password"}""")
                            .jsonObject.getValue("participantId").jsonPrimitive.content
                        val first = client.create("/participants", """{"firstName":"First","lastName":"Guest"}""").id()
                        val second = client.create("/participants", """{"firstName":"Second","lastName":"Guest"}""").id()
                        val id = client.create("/events", """{"name":"Trip","participantIds":["$organizer","$first","$second"]}""").id()
                        val path = "/events/$id"
                        val activity = client.create("$path/activities", """{"name":"Hotel","participantIds":["$first","$second"]}""").id()
                        val operation = Uuid.random()
                        val body = """{"name":"Hotel","amountKopecks":1000,"payerId":"$first","activityId":"$activity","clientId":"$operation","split":{"mode":"WEIGHTED","values":{"$first":1,"$second":3}}}"""
                        assertEquals(operation.toString(), client.create("$path/expenses", body).id())
                        assertEquals(operation.toString(), client.create("$path/expenses", body).id())
                        val preview = client.call(HttpMethod.Get, "$path/calculation").jsonObject
                        val pending = preview.getValue("transfers").jsonArray.single().jsonObject
                        assertEquals("750", pending.getValue("amountKopecks").jsonPrimitive.content)
                        assertEquals(0, preview.getValue("rounds").jsonArray.size)
                        client.call(HttpMethod.Patch, "/expenses/$operation", """{"name":"Missing version"}""", HttpStatusCode.BadRequest)
                        client.call(HttpMethod.Delete, "/expenses/$operation", status = HttpStatusCode.BadRequest)
                        client.call(HttpMethod.Patch, "/expenses/$operation", """{"expectedVersion":0,"name":"Stale"}""", HttpStatusCode.Conflict)
                        client.call(HttpMethod.Delete, "/expenses/$operation?expectedVersion=0", status = HttpStatusCode.Conflict)
                        assertEquals("Hotel", client.call(HttpMethod.Get, "/expenses/$operation").jsonObject.getValue("name").jsonPrimitive.content)
                        val fixed = client.call(HttpMethod.Post, "$path/settlements").jsonObject.getValue("rounds").jsonArray
                        assertEquals(1, fixed.size)
                        client.create("$path/expenses", """{"name":"Late receipt","amountKopecks":200,"payerId":"$first","debtorIds":["$first","$second"]}""")
                        val rounds = client.call(HttpMethod.Get, "$path/calculation").jsonObject.getValue("rounds").jsonArray
                        assertEquals(fixed.single(), rounds.first())
                        assertEquals(
                            "100",
                            rounds.last().jsonObject.getValue("transfers").jsonArray.single().jsonObject.getValue("amountKopecks").jsonPrimitive.content,
                        )
                        grpc.shutdownNow()
                        grpc.awaitTermination(5, TimeUnit.SECONDS)
                        assertEquals(rounds, client.call(HttpMethod.Get, "$path/settlements").jsonObject.getValue("rounds").jsonArray)
                        val lateId = Uuid.random()
                        val late = """{"name":"Receipt during outage","amountKopecks":200,"payerId":"$first","debtorIds":["$first","$second"],"clientId":"$lateId"}"""
                        val error = client.call(HttpMethod.Post, "$path/expenses", late, HttpStatusCode.ServiceUnavailable)
                        assertEquals("UNAVAILABLE", error.jsonObject.getValue("code").jsonPrimitive.content)
                        client.call(HttpMethod.Get, "/expenses/$lateId", status = HttpStatusCode.NotFound)
                        assertEquals(2, client.call(HttpMethod.Get, "$path/expenses").jsonArray.size)
                    }
                }
            }
        } finally {
            grpc.shutdownNow()
        }
    }

    private fun JsonElement.id(): String = jsonObject.getValue("id").jsonPrimitive.content

    private suspend fun HttpClient.create(path: String, body: String): JsonElement = call(HttpMethod.Post, path, body, HttpStatusCode.Created)

    private suspend fun HttpClient.call(
        verb: HttpMethod,
        path: String,
        body: String? = null,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): JsonElement {
        val response = request("/square-up$path") {
            method = verb
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        val text = response.bodyAsText()
        assertEquals(status, response.status, text)
        return Json.parseToJsonElement(text)
    }
}
