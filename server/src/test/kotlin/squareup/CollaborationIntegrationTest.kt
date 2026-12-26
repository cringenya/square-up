package squareup

import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.get
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import squareup.api.configureSquareUpApi
import squareup.application.account.AdminAccount
import squareup.bootstrap.ServerRuntime
import squareup.persistence.DatabaseConfig
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

class CollaborationIntegrationTest {
    @Test
    fun `documents resume and private files can only be removed by their author`() {
        val password = "integration-test-password"
        val admin = AdminAccount("Ada", "Lovelace", "organizer@example.test", "organizer", password)
        EmbeddedPostgres.start().use { postgres ->
            val database = DatabaseConfig(postgres.getJdbcUrl("postgres", "postgres"), "postgres", "", listOf("classpath:db/migration"))
            ServerRuntime(database, admin).use { runtime ->
                testApplication {
                    application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                    val organizer = createClient { install(HttpCookies) }
                    val member = createClient { install(HttpCookies) }

                    suspend fun request(
                        method: HttpMethod,
                        path: String,
                        body: String,
                        status: HttpStatusCode,
                        asOrganizer: Boolean = true,
                    ): String {
                        val client = if (asOrganizer) organizer else member
                        val response = client.request("/square-up$path") {
                            this.method = method
                            if (body.isNotEmpty()) {
                                contentType(ContentType.Application.Json)
                                setBody(body)
                            }
                        }
                        val text = response.bodyAsText()
                        assertEquals(status, response.status, text)
                        return text
                    }

                    fun String.id(): String = Json.parseToJsonElement(this).jsonObject.getValue("id").jsonPrimitive.content

                    request(HttpMethod.Post, "/auth/login", """{"login":"organizer","password":"$password"}""", HttpStatusCode.OK)
                    val guest = request(HttpMethod.Post, "/participants", """{"firstName":"Trip","lastName":"Guest"}""", HttpStatusCode.Created).id()
                    val reader = request(HttpMethod.Post, "/participants", """{"firstName":"Trip","lastName":"Reader"}""", HttpStatusCode.Created).id()
                    request(
                        HttpMethod.Post,
                        "/auth/register",
                        """{"participantId":"$reader","email":"reader@example.test","login":"reader","password":"$password"}""",
                        HttpStatusCode.Created,
                        false,
                    )
                    request(HttpMethod.Post, "/auth/login", """{"login":"reader","password":"$password"}""", HttpStatusCode.OK, false)
                    val readerEvent = request(HttpMethod.Post, "/events", """{"name":"Reader trip","participantIds":["$guest"]}""", HttpStatusCode.Created, false).id()
                    val readerParticipants = Json.parseToJsonElement(
                        request(HttpMethod.Get, "/events/$readerEvent/participants", "", HttpStatusCode.OK, false)
                    ).jsonArray.map { it.jsonObject }
                    assertEquals(reader, readerParticipants.single { it["organizer"]?.jsonPrimitive?.content == "true" }.getValue("id").jsonPrimitive.content)
                    val event = request(
                        HttpMethod.Post,
                        "/events",
                        """{"name":"Trip","participantIds":["$guest","$reader"]}""",
                        HttpStatusCode.Created,
                    ).id()
                    val path = "/events/$event"
                    val document = Uuid.random()
                    val draft = """{"clientId":"$document","name":"Ticket.txt","contentType":"text/plain","sizeBytes":5,"audience":["$guest"]}"""
                    request(HttpMethod.Post, "$path/documents", draft, HttpStatusCode.Created)
                    request(HttpMethod.Post, "$path/documents/$document/complete", "", HttpStatusCode.Conflict)
                    val part = """{"base64":"aGVsbG8="}"""
                    request(HttpMethod.Put, "$path/documents/$document/parts/0", part, HttpStatusCode.OK)
                    request(HttpMethod.Put, "$path/documents/$document/parts/0", part, HttpStatusCode.OK)
                    val resume = request(HttpMethod.Post, "$path/documents", draft, HttpStatusCode.Created)
                    assertEquals("[0]", Json.parseToJsonElement(resume).jsonObject.getValue("receivedParts").toString())
                    request(HttpMethod.Post, "$path/documents/$document/complete", "", HttpStatusCode.OK)
                    request(HttpMethod.Post, "$path/documents/$document/complete", "", HttpStatusCode.OK)
                    assertContentEquals("hello".encodeToByteArray(), organizer.get("/square-up$path/documents/$document/content").bodyAsBytes())
                    request(HttpMethod.Get, "$path/documents/$document/content", "", HttpStatusCode.NotFound, false)
                    assertEquals("[]", request(HttpMethod.Get, "$path/documents", "", HttpStatusCode.OK, false))
                    request(HttpMethod.Post, "$path/chat/messages", """{"text":"Group message"}""", HttpStatusCode.Created, false)
                    val privateChat = request(HttpMethod.Get, "$path/chat", "", HttpStatusCode.OK)
                    assertEquals(2, Json.parseToJsonElement(privateChat).jsonArray.size)
                    val memberChat = request(HttpMethod.Get, "$path/chat", "", HttpStatusCode.OK, false)
                    assertEquals("MESSAGE", Json.parseToJsonElement(memberChat).jsonArray.single().jsonObject.getValue("type").jsonPrimitive.content)
                    request(HttpMethod.Delete, "$path/documents/$document", "", HttpStatusCode.Forbidden, false)
                    assertContentEquals("hello".encodeToByteArray(), organizer.get("/square-up$path/documents/$document/content").bodyAsBytes())
                    repeat(2) { request(HttpMethod.Delete, "$path/documents/$document", "", HttpStatusCode.NoContent) }
                    request(HttpMethod.Get, "$path/documents/$document/content", "", HttpStatusCode.NotFound)
                    assertEquals("[]", request(HttpMethod.Get, "$path/documents", "", HttpStatusCode.OK))
                    val remainingChat = request(HttpMethod.Get, "$path/chat", "", HttpStatusCode.OK)
                    assertEquals("MESSAGE", Json.parseToJsonElement(remainingChat).jsonArray.single().jsonObject.getValue("type").jsonPrimitive.content)
                    request(HttpMethod.Delete, "$path/participants/$guest", "", HttpStatusCode.NoContent)
                    val afterRemoval = Json.parseToJsonElement(request(HttpMethod.Get, path, "", HttpStatusCode.OK, false)).jsonObject
                    assertEquals("Trip Guest", afterRemoval.getValue("historicalParticipantNames").jsonObject.getValue(guest).jsonPrimitive.content)
                    assertEquals(listOf(reader), afterRemoval.getValue("participantIds").jsonArray.map { it.jsonPrimitive.content })
                }
            }
            postgres.postgresDatabase.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT count(*) FROM public.document_chunks").use { rows ->
                        rows.next()
                        assertEquals(0, rows.getInt(1))
                    }
                }
            }
        }
    }
}
