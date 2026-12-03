package squareup

import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import squareup.api.configureSquareUpApi
import squareup.api.http.configureHttp
import squareup.application.account.AdminAccount
import squareup.bootstrap.ServerRuntime
import squareup.bootstrap.StorageMode
import squareup.persistence.DatabaseConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class ApiIntegrationTest {
    private val password = "A password for API tests"

    @Test
    fun `serves account login through the optional JDBC runtime`() {
        withRuntime(StorageMode.JDBC) { runtime ->
            testApplication {
                application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                assertEquals(HttpStatusCode.OK, client.request("/health").status)
                val login = client.request("/square-up/auth/login") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"login":"admin","password":"$password"}""")
                }
                assertEquals(HttpStatusCode.OK, login.status)
            }
        }
    }

    @Test
    fun `handles parallel readiness requests with R2DBC`() {
        withRuntime { runtime ->
            testApplication {
                application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                val responses = coroutineScope {
                    (1..20).map { async { client.request("/health").status } }.awaitAll()
                }
                assertTrue(responses.all { it == HttpStatusCode.OK })
            }
        }
    }

    @Test
    fun `hides unexpected exception details in HTTP 500`() = testApplication {
        application {
            configureHttp()
            routing { get("/unexpected") { throw IllegalStateException("private database detail") } }
        }
        val response = client.request("/unexpected")
        assertEquals(HttpStatusCode.InternalServerError, response.status)
        assertEquals("INTERNAL_ERROR", response.let { response -> parseObject(response.bodyAsText()) }.string("code"))
        assertFalse(response.bodyAsText().contains("private database detail"))
        assertFalse(response.bodyAsText().contains("IllegalStateException"))
    }

    @Test
    fun `serves Ktor Swagger UI and complete resolvable OpenAPI without authentication`() {
        withRuntime { runtime ->
            testApplication {
                application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                for ((path, type) in listOf("/swagger" to "text/html", "/swagger/documentation.json" to "application/json")) {
                    val response = client.request(path)
                    assertEquals(HttpStatusCode.OK, response.status, path)
                    assertTrue(response.headers[HttpHeaders.ContentType].orEmpty().contains(type), path)
                }
                assertTrue(client.request("/swagger").bodyAsText().contains("SwaggerUIBundle"))
                val document = client.request("/swagger/documentation.json").let { response -> parseObject(response.bodyAsText()) }
                assertEquals("3.0.3", document.string("openapi"))
                val paths = document.getValue("paths").jsonObject
                val operations = paths.values.flatMap { it.jsonObject.values }.map { it.jsonObject }
                assertEquals(51, operations.size)
                assertEquals(operations.size, operations.map { it.string("operationId") }.toSet().size)
                for ((path, methods) in paths) {
                    for (operation in methods.jsonObject.values) {
                        val parameters = operation.jsonObject["parameters"]?.jsonArray.orEmpty().map { value ->
                            val parameter = value.jsonObject
                            val reference = parameter["\$ref"]?.jsonPrimitive?.content
                            if (reference == null) {
                                parameter
                            } else {
                                document.getValue("components").jsonObject
                                    .getValue("parameters").jsonObject.getValue(reference.substringAfterLast('/')).jsonObject
                            }
                        }
                        val actualIds = parameters.map { it.jsonObject }.filter { it.string("in") == "path" }.map { it.string("name") }.toSet()
                        val expectedIds = Regex("\\{([^}]+)}").findAll(path).map { it.groupValues[1] }.toSet()
                        assertEquals(expectedIds, actualIds, path)
                        assertTrue(operation.jsonObject.getValue("responses").jsonObject.keys.any { it.startsWith("2") }, path)
                    }
                }
                fun checkReferences(value: JsonElement) {
                    when (value) {
                        is JsonObject -> {
                            val reference = value["\$ref"]?.jsonPrimitive?.content
                            if (reference != null) {
                                assertTrue(reference.startsWith("#/"))
                                var target: JsonElement = document
                                for (part in reference.removePrefix("#/").split('/')) target = target.jsonObject.getValue(part)
                            }
                            value.values.forEach(::checkReferences)
                        }
                        is JsonArray -> value.forEach(::checkReferences)
                        else -> {}
                    }
                }
                checkReferences(document)
                assertEquals(HttpStatusCode.NotFound, client.request("/docs/").status)
                assertEquals(HttpStatusCode.NotFound, client.request("/docs/explorer.js").status)
                assertEquals(HttpStatusCode.Unauthorized, client.request("/square-up" + "/users/me") { method = HttpMethod.Get }.status)
            }
        }
    }

    @Test
    fun `performs registration event expense calculation profile editing and logout over HTTP`() {
        withRuntime { runtime ->
            testApplication {
                application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                val admin = createClient { install(HttpCookies) }
                assertEquals(
                    HttpStatusCode.OK,
                    admin.request("/square-up/auth/login") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"login":"${"admin"}","password":"$password"}""")
                    }.status,
                )
                val free = admin.request("/square-up" + "/participants") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"firstName":"Анна","lastName":"Иванова"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                val registered = client.request("/square-up" + "/auth/register") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"participantId":"${free.id}","email":"anna@example.test","login":"anna","password":"$password"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                val user = createClient { install(HttpCookies) }
                val loggedIn = user.request("/square-up/auth/login") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"login":"${"anna"}","password":"$password"}""")
                }
                assertEquals(HttpStatusCode.OK, loggedIn.status)
                assertFalse(loggedIn.bodyAsText().contains("password", ignoreCase = true))
                assertEquals(registered.id, user.request("/square-up" + "/users/me") { method = HttpMethod.Get }.let { response -> parseObject(response.bodyAsText()) }.id)
                assertEquals(
                    HttpStatusCode.OK,
                    user.request("/square-up" + "/participants/${free.id}") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"firstName":"Аня"}""")
                    }.status,
                )
                assertEquals("Аня", user.request("/square-up" + "/users/${registered.id}") { method = HttpMethod.Get }.let { response -> parseObject(response.bodyAsText()) }.string("firstName"))
                val event = user.request("/square-up" + "/events") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"name":"Поездка"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                val guest = user.request("/square-up" + "/events/${event.id}/participants") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"firstName":"Павел","lastName":"Петров"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                assertEquals(2, user.request("/square-up" + "/events/${event.id}/participants") { method = HttpMethod.Get }.let { response -> parseArray(response.bodyAsText()) }.size)
                assertEquals(1, user.request("/square-up" + "/events") { method = HttpMethod.Get }.let { response -> parseArray(response.bodyAsText()) }.size)
                val expense = user.request("/square-up" + "/events/${event.id}/expenses") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"name":"Обед","amountKopecks":100,"payerId":"${free.id}","debtorIds":["${free.id}","${guest.id}"]}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                assertEquals(expense, user.request("/square-up" + "/expenses/${expense.id}") { method = HttpMethod.Get }.let { response -> parseObject(response.bodyAsText()) })
                assertEquals(100, expense.getValue("shares").jsonObject.values.sumOf { it.jsonPrimitive.long })
                assertEquals(1, user.request("/square-up" + "/events/${event.id}/expenses") { method = HttpMethod.Get }.let { response -> parseArray(response.bodyAsText()) }.size)
                assertEquals(1, user.request("/square-up" + "/participants/${free.id}/expenses") { method = HttpMethod.Get }.let { response -> parseArray(response.bodyAsText()) }.size)
                val calculation = user.request("/square-up" + "/events/${event.id}/calculation") { method = HttpMethod.Get }.let { response -> parseObject(response.bodyAsText()) }
                val transfer = calculation.getValue("transfers").jsonArray.single().jsonObject
                assertEquals(guest.id, transfer.string("fromParticipantId"))
                assertEquals(free.id, transfer.string("toParticipantId"))
                assertEquals(50, transfer.getValue("amountKopecks").jsonPrimitive.long)
                val renamed = user.request("/square-up" + "/expenses/${expense.id}") {
                    method = HttpMethod.Patch
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"name":"Ужин","expectedVersion":${expense.getValue("version")}}""")
                }.let { response -> parseObject(response.bodyAsText()) }
                assertEquals(expense.getValue("shares"), renamed.getValue("shares"))
                assertEquals(
                    HttpStatusCode.OK,
                    user.request("/square-up" + "/events/${event.id}") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"name":"Выходные"}""")
                    }.status,
                )
                assertEquals(HttpStatusCode.NoContent, user.request("/square-up" + "/auth/logout") { method = HttpMethod.Post }.status)
                assertEquals(HttpStatusCode.Unauthorized, user.request("/square-up" + "/users/me") { method = HttpMethod.Get }.status)
            }
        }
    }

    @Test
    fun `provides admin CRUD role changes and membership management without joining event`() {
        withRuntime { runtime ->
            testApplication {
                application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                val admin = createClient { install(HttpCookies) }
                val adminProfile = admin.request("/square-up/auth/login") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"login":"${"admin"}","password":"$password"}""")
                }.let { response -> parseObject(response.bodyAsText()) }
                val adminParticipant = adminProfile.string("participantId")
                val participant = admin.request("/square-up" + "/participants") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"firstName":"Иван","lastName":"Иванов"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                val account = admin.request("/square-up" + "/users") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"participantId":"${participant.id}","email":"ivan@example.test","login":"ivan","password":"$password","role":"ADMIN"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                assertEquals(2, admin.request("/square-up" + "/users") { method = HttpMethod.Get }.let { response -> parseArray(response.bodyAsText()) }.size)
                assertEquals(
                    HttpStatusCode.OK,
                    admin.request("/square-up" + "/users/${account.id}/role") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"role":"USER"}""")
                    }.status,
                )
                assertEquals(
                    HttpStatusCode.OK,
                    admin.request("/square-up" + "/users/${account.id}") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"login":"renamed","lastName":"Петров"}""")
                    }.status,
                )
                assertEquals("renamed", admin.request("/square-up" + "/users/${account.id}") { method = HttpMethod.Get }.let { response -> parseObject(response.bodyAsText()) }.string("login"))
                assertEquals(
                    HttpStatusCode.OK,
                    admin.request("/square-up" + "/participants/${participant.id}") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"firstName":"Ваня"}""")
                    }.status,
                )
                assertEquals("Ваня", admin.request("/square-up" + "/participants/${participant.id}") { method = HttpMethod.Get }.let { response -> parseObject(response.bodyAsText()) }.string("firstName"))
                assertEquals(2, admin.request("/square-up" + "/participants") { method = HttpMethod.Get }.let { response -> parseArray(response.bodyAsText()) }.size)
                val event = admin.request("/square-up" + "/events") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"name":"Встреча","participantIds":["${participant.id}"]}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                assertFalse(event.getValue("participantIds").jsonArray.any { it.jsonPrimitive.content == adminParticipant })
                assertEquals(HttpStatusCode.OK, admin.request("/square-up" + "/events/${event.id}/participants/$adminParticipant") { method = HttpMethod.Put }.status)
                assertEquals(HttpStatusCode.NoContent, admin.request("/square-up" + "/events/${event.id}/participants/$adminParticipant") { method = HttpMethod.Delete }.status)
                val expense = admin.request("/square-up" + "/events/${event.id}/expenses") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"name":"Такси","amountKopecks":500,"payerId":"${participant.id}","debtorIds":["${participant.id}"]}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                assertEquals(adminParticipant, expense.string("authorId"))
                assertEquals(1, admin.request("/square-up" + "/expenses") { method = HttpMethod.Get }.let { response -> parseArray(response.bodyAsText()) }.size)
                assertEquals(HttpStatusCode.Conflict, admin.request("/square-up" + "/events/${event.id}") { method = HttpMethod.Delete }.status)
                assertEquals(HttpStatusCode.NoContent, admin.request("/square-up" + "/expenses/${expense.id}?expectedVersion=${expense.getValue("version")}") { method = HttpMethod.Delete }.status)
                assertEquals(HttpStatusCode.NoContent, admin.request("/square-up" + "/events/${event.id}") { method = HttpMethod.Delete }.status)
                assertEquals(HttpStatusCode.NotFound, admin.request("/square-up" + "/events/${event.id}") { method = HttpMethod.Get }.status)
                assertEquals(HttpStatusCode.NoContent, admin.request("/square-up" + "/users/${account.id}") { method = HttpMethod.Delete }.status)
                assertEquals(HttpStatusCode.NotFound, admin.request("/square-up" + "/users/${account.id}") { method = HttpMethod.Get }.status)
                assertEquals(HttpStatusCode.NoContent, admin.request("/square-up" + "/participants/${participant.id}") { method = HttpMethod.Delete }.status)
                assertEquals(HttpStatusCode.NotFound, admin.request("/square-up" + "/participants/${participant.id}") { method = HttpMethod.Get }.status)
                assertEquals(
                    HttpStatusCode.Conflict,
                    admin.request("/square-up" + "/users/${adminProfile.id}/role") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"role":"USER"}""")
                    }.status,
                )
            }
        }
    }

    @Test
    fun `validates JSON ids money immutable fields and content type`() {
        withRuntime { runtime ->
            testApplication {
                application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                val admin = createClient { install(HttpCookies) }
                val profile = admin.request("/square-up/auth/login") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"login":"${"admin"}","password":"$password"}""")
                }.let { response -> parseObject(response.bodyAsText()) }
                val participant = profile.string("participantId")
                assertEquals(
                    HttpStatusCode.BadRequest,
                    client.request("/square-up" + "/auth/login") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("{")
                    }.status,
                )
                assertEquals(
                    HttpStatusCode.BadRequest,
                    client.request("/square-up" + "/auth/login") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"login":"admin"}""")
                    }.status,
                )
                assertEquals(
                    HttpStatusCode.BadRequest,
                    client.request("/square-up" + "/auth/login") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"login":"admin","password":"$password","role":"ADMIN"}""")
                    }.status,
                )
                assertEquals(
                    HttpStatusCode.UnsupportedMediaType,
                    client.request("/square-up/auth/login") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "text/plain")
                        setBody("text")
                    }.status,
                )
                assertEquals(HttpStatusCode.Unauthorized, client.request("/square-up" + "/events") { method = HttpMethod.Get }.status)
                assertEquals(
                    HttpStatusCode.Unauthorized,
                    client.request("/square-up" + "/auth/login") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"login":"admin","password":"Wrong password here"}""")
                    }.status,
                )
                assertEquals(HttpStatusCode.BadRequest, admin.request("/square-up" + "/events/invalid") { method = HttpMethod.Get }.status)
                assertEquals(HttpStatusCode.NotFound, admin.request("/square-up" + "/events/${Uuid.random()}") { method = HttpMethod.Get }.status)
                val event = admin.request("/square-up" + "/events") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"name":"Проверка","participantIds":["$participant"]}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                for (amount in listOf("0", "-1", "4294967296", "1.5", "9223372036854775808")) {
                    val response = admin.request("/square-up" + "/events/${event.id}/expenses") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"name":"Расход","amountKopecks":$amount,"payerId":"$participant","debtorIds":["$participant"]}""")
                    }
                    assertEquals(HttpStatusCode.BadRequest, response.status)
                    assertEquals("INVALID_REQUEST", response.let { response -> parseObject(response.bodyAsText()) }.string("code"))
                }
                val expense = admin.request("/square-up" + "/events/${event.id}/expenses") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"name":"Большой расход","amountKopecks":4294967295,"payerId":"$participant","debtorIds":["$participant"]}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                assertEquals(4294967295, expense.getValue("amountKopecks").jsonPrimitive.long)
                for (field in listOf("authorId", "eventId")) {
                    assertEquals(
                        HttpStatusCode.BadRequest,
                        admin.request("/square-up" + "/expenses/${expense.id}") {
                            method = HttpMethod.Patch
                            header(HttpHeaders.ContentType, "application/json")
                            setBody("""{"$field":"$participant","expectedVersion":${expense.getValue("version")}}""")
                        }.status,
                    )
                }
                val foreign = admin.request("/square-up/auth/logout") {
                    method = HttpMethod.Post
                    header(HttpHeaders.Origin, "https://foreign.example")
                }
                assertEquals(HttpStatusCode.Forbidden, foreign.status)
                assertEquals(HttpStatusCode.OK, admin.request("/square-up" + "/users/me") { method = HttpMethod.Get }.status)
                val missing = client.request("/square-up" + "/missing") { method = HttpMethod.Get }
                assertEquals(HttpStatusCode.NotFound, missing.status)
                assertEquals("NOT_FOUND", missing.let { response -> parseObject(response.bodyAsText()) }.string("code"))
            }
        }
    }

    @Test
    fun `enforces ownership unique accounts last registered member and read access after exit`() {
        withRuntime { runtime ->
            testApplication {
                application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                val admin = createClient { install(HttpCookies) }
                val adminProfile = admin.request("/square-up/auth/login") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"login":"${"admin"}","password":"$password"}""")
                }.let { response -> parseObject(response.bodyAsText()) }
                val first = admin.request("/square-up" + "/participants") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"firstName":"Анна","lastName":"Иванова"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                val second = admin.request("/square-up" + "/participants") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"firstName":"Павел","lastName":"Петров"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                val registration = """{"participantId":"${first.id}","email":"anna@example.test","login":"anna","password":"$password"}"""
                assertEquals(
                    HttpStatusCode.Created,
                    client.request("/square-up" + "/auth/register") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody(registration)
                    }.status,
                )
                assertEquals(
                    HttpStatusCode.Conflict,
                    client.request("/square-up" + "/auth/register") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody(registration)
                    }.status,
                )
                assertEquals(
                    HttpStatusCode.Conflict,
                    client.request("/square-up" + "/auth/register") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"participantId":"${second.id}","email":"other@example.test","login":"anna","password":"$password"}""")
                    }.status,
                )
                val other = admin.request("/square-up" + "/users") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"participantId":"${second.id}","email":"pavel@example.test","login":"pavel","password":"$password"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                val user = createClient { install(HttpCookies) }
                user.request("/square-up/auth/login") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"login":"${"anna"}","password":"$password"}""")
                }
                assertEquals(HttpStatusCode.Forbidden, user.request("/square-up" + "/users") { method = HttpMethod.Get }.status)
                assertEquals(
                    HttpStatusCode.Forbidden,
                    user.request("/square-up" + "/participants") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"firstName":"Нельзя","lastName":"Создать"}""")
                    }.status,
                )
                assertEquals(
                    HttpStatusCode.Forbidden,
                    user.request("/square-up" + "/participants/${second.id}") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"firstName":"Нельзя"}""")
                    }.status,
                )
                assertEquals(
                    HttpStatusCode.Forbidden,
                    user.request("/square-up" + "/users/${other.id}/role") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"role":"ADMIN"}""")
                    }.status,
                )
                val event = user.request("/square-up" + "/events") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"name":"Выход"}""")
                }.let { response -> createdObject(response.status, response.bodyAsText()) }
                assertEquals(HttpStatusCode.Conflict, user.request("/square-up" + "/events/${event.id}/participants/${first.id}") { method = HttpMethod.Delete }.status)
                assertEquals(HttpStatusCode.OK, user.request("/square-up" + "/events/${event.id}/participants/${second.id}") { method = HttpMethod.Put }.status)
                assertEquals(HttpStatusCode.NoContent, user.request("/square-up" + "/events/${event.id}/participants/${first.id}") { method = HttpMethod.Delete }.status)
                assertEquals(HttpStatusCode.OK, user.request("/square-up" + "/events/${event.id}") { method = HttpMethod.Get }.status)
                assertEquals(HttpStatusCode.OK, user.request("/square-up" + "/events/${event.id}/calculation") { method = HttpMethod.Get }.status)
                assertEquals(
                    HttpStatusCode.Forbidden,
                    user.request("/square-up" + "/events/${event.id}") {
                        method = HttpMethod.Patch
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"name":"Нельзя"}""")
                    }.status,
                )
                assertEquals(HttpStatusCode.Forbidden, user.request("/square-up" + "/events/${event.id}") { method = HttpMethod.Delete }.status)
                assertEquals(HttpStatusCode.Forbidden, user.request("/square-up" + "/participants/${adminProfile.string("participantId")}/expenses") { method = HttpMethod.Get }.status)
            }
        }
    }

    @Test
    fun `reports database readiness and invalidates all sessions after password change`() {
        withRuntime { runtime ->
            testApplication {
                application { configureSquareUpApi(runtime.services, runtime.sessions, false, runtime::checkHealth) }
                assertEquals("UP", client.request("/health").let { response -> parseObject(response.bodyAsText()) }.string("status"))
                val first = createClient { install(HttpCookies) }
                val second = createClient { install(HttpCookies) }
                val profile = first.request("/square-up/auth/login") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"login":"${"admin"}","password":"$password"}""")
                }.let { response -> parseObject(response.bodyAsText()) }
                second.request("/square-up/auth/login") {
                    method = HttpMethod.Post
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"login":"${"admin"}","password":"$password"}""")
                }
                val changed = first.request("/square-up" + "/users/${profile.id}") {
                    method = HttpMethod.Patch
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("""{"password":"A changed API password"}""")
                }
                assertEquals(HttpStatusCode.OK, changed.status)
                assertEquals(HttpStatusCode.Unauthorized, first.request("/square-up" + "/users/me") { method = HttpMethod.Get }.status)
                assertEquals(HttpStatusCode.Unauthorized, second.request("/square-up" + "/users/me") { method = HttpMethod.Get }.status)
                assertEquals(
                    HttpStatusCode.OK,
                    second.request("/square-up" + "/auth/login") {
                        method = HttpMethod.Post
                        header(HttpHeaders.ContentType, "application/json")
                        setBody("""{"login":"admin","password":"A changed API password"}""")
                    }.status,
                )
                runtime.close()
                val health = client.request("/health")
                assertEquals(HttpStatusCode.ServiceUnavailable, health.status)
                assertEquals("UNAVAILABLE", health.let { response -> parseObject(response.bodyAsText()) }.string("code"))
                val failure = second.request("/square-up" + "/users/me") { method = HttpMethod.Get }
                assertEquals(HttpStatusCode.InternalServerError, failure.status)
                assertFalse(failure.bodyAsText().contains("SQLException"))
            }
        }
    }

    private fun parseObject(content: String): JsonObject = Json.parseToJsonElement(content).jsonObject
    private fun parseArray(content: String): JsonArray = Json.parseToJsonElement(content).jsonArray
    private fun createdObject(status: HttpStatusCode, content: String): JsonObject {
        assertEquals(HttpStatusCode.Created, status, content)
        return parseObject(content)
    }

    private val JsonObject.id: String get() = string("id")
    private fun JsonObject.string(name: String): String = getValue(name).jsonPrimitive.content

    private fun withRuntime(mode: StorageMode = StorageMode.R2DBC, block: (ServerRuntime) -> Unit) {
        EmbeddedPostgres.start().use { postgres ->
            ServerRuntime(DatabaseConfig(postgres.getJdbcUrl("postgres", "postgres"), "postgres", "", listOf("classpath:db/migration")), AdminAccount("Admin", "Person", "admin@example.test", "admin", password), storageMode = mode).use(block)
        }
    }
}
