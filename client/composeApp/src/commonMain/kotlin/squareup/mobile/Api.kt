package squareup.mobile

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.cookies
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlin.io.encoding.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

class RequestFailure(val status: Int, message: String) : Exception(message)

fun normalizeAddress(raw: String): String? {
    val address = raw.trim().trimEnd('/')
    val url = runCatching { Url(address) }.getOrNull() ?: return null
    if (!address.startsWith("http://") && !address.startsWith("https://")) return null
    if (url.host.isBlank() || url.encodedPath !in listOf("", "/", "/square-up") || url.parameters.names().isNotEmpty() || url.fragment.isNotEmpty() || url.user != null || url.password != null) return null
    return address.removeSuffix("/square-up")
}

class Api(address: String) {
    val base = address.trimEnd('/') + "/square-up"
    private val sessionCookieName = "squareup_session"
    private val sessionCookies = AcceptAllCookiesStorage()
    private val format = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val client = HttpClient {
        expectSuccess = false
        followRedirects = false
        install(ContentNegotiation) { json(format) }
        install(HttpCookies) { storage = sessionCookies }
        install(HttpTimeout) {
            requestTimeoutMillis = 12000
            connectTimeoutMillis = 8000
            socketTimeoutMillis = 12000
        }
    }

    fun close() = client.close()

    suspend fun savedSession(): String? = client.cookies(base)
        .firstOrNull { it.name == sessionCookieName }
        ?.let { renderSetCookieHeader(it) }

    suspend fun restoreSession(savedCookie: String): User {
        val cookie = parseServerSetCookieHeader(savedCookie)
        check(cookie.name == sessionCookieName)
        sessionCookies.addCookie(Url(base), cookie)
        return me()
    }

    private suspend fun call(method: HttpMethod, path: String, payload: String? = null): HttpResponse {
        val response = client.request(base + path) {
            this.method = method
            accept(ContentType.Application.Json)
            if (payload != null) {
                contentType(ContentType.Application.Json)
                setBody(payload)
            }
        }
        if (!response.status.isSuccess()) {
            val error = runCatching { format.decodeFromString<ApiError>(response.bodyAsText()) }.getOrNull()
            val message = when (response.status.value) {
                400 -> "Проверьте введённые данные"
                401 -> "Не удалось войти или сессия истекла"
                403 -> "Недостаточно прав"
                404 -> "Объект не найден"
                409 -> "Данные изменились или уже существуют. Обновите экран"
                503 -> "Сервис недоступен"
                504 -> "Сервер не ответил вовремя"
                in 500..599 -> "Ошибка сервера"
                else -> "Не удалось выполнить запрос"
            }
            throw RequestFailure(response.status.value, "$message (${response.status.value})" + if (error != null && response.status.value in 400..499) ": ${error.message}" else "")
        }
        return response
    }

    private suspend inline fun <reified T> get(path: String): T = call(HttpMethod.Get, path).body()
    private suspend inline fun <reified T> send(method: HttpMethod, path: String, body: T) {
        call(method, path, format.encodeToString(body))
    }
    private fun obj(vararg values: Pair<String, String>) = buildJsonObject { values.forEach { (key, value) -> put(key, value) } }
    suspend fun login(login: String, password: String): User = try {
        call(HttpMethod.Post, "/auth/login", obj("login" to login, "password" to password).toString()).body()
    } catch (e: RequestFailure) {
        if (e.status == 401) throw RequestFailure(401, "Неправильный логин или пароль")
        throw e
    }
    suspend fun register(id: String, email: String, login: String, password: String) =
        send(HttpMethod.Post, "/auth/register", obj("participantId" to id, "email" to email, "login" to login, "password" to password))
    suspend fun logout() { call(HttpMethod.Post, "/auth/logout") }
    suspend fun me(): User = get("/users/me")
    suspend fun events(): List<Event> = get("/events")
    suspend fun event(id: String): EventData = coroutineScope {
        val event = async { get<Event>("/events/$id") }
        val people = async { get<List<Person>>("/events/$id/participants") }
        val expenses = async { get<List<Expense>>("/events/$id/expenses") }
        val calculation = async { get<Calculation>("/events/$id/calculation") }
        val activities = async { get<List<Activity>>("/events/$id/activities") }
        val sponsors = async { get<List<Sponsorship>>("/events/$id/sponsorships") }
        val chat = async { get<List<FeedEntry>>("/events/$id/chat") }
        val docs = async { get<List<Document>>("/events/$id/documents") }
        EventData(event.await(), people.await(), expenses.await(), calculation.await(), activities.await(), sponsors.await(), chat.await(), docs.await())
    }
    suspend fun calculation(id: String): Calculation = get("/events/$id/calculation")
    suspend fun createEvent(name: String, participantId: String): Event =
        call(HttpMethod.Post, "/events", buildJsonObject {
            put("name", name)
            putJsonArray("participantIds") { add(participantId) }
        }.toString()).body()
    suspend fun renameEvent(id: String, name: String) = send(HttpMethod.Patch, "/events/$id", obj("name" to name))
    suspend fun deleteEvent(id: String) { call(HttpMethod.Delete, "/events/$id") }
    suspend fun renameParticipant(id: String, first: String, last: String) =
        send(HttpMethod.Patch, "/participants/$id", obj("firstName" to first, "lastName" to last))
    suspend fun guest(event: String, first: String, last: String) =
        send(HttpMethod.Post, "/events/$event/participants", obj("firstName" to first, "lastName" to last))
    suspend fun addParticipant(event: String, id: String) { call(HttpMethod.Put, "/events/$event/participants/$id") }
    suspend fun removeParticipant(event: String, id: String) { call(HttpMethod.Delete, "/events/$event/participants/$id") }
    suspend fun createExpense(event: String, request: ExpenseRequest) = send(HttpMethod.Post, "/events/$event/expenses", request)
    suspend fun editExpense(id: String, request: ExpenseUpdate) = send(HttpMethod.Patch, "/expenses/$id", request)
    suspend fun deleteExpense(expense: Expense) { call(HttpMethod.Delete, "/expenses/${expense.id}?expectedVersion=${expense.version}") }
    suspend fun history(event: String, expense: String): List<Revision> = get("/events/$event/expenses/$expense/history")
    suspend fun fix(event: String) { call(HttpMethod.Post, "/events/$event/settlements") }
    suspend fun correct(event: String, transfer: String, amount: Long) =
        send(HttpMethod.Patch, "/events/$event/settlements/transfers/$transfer", buildJsonObject { put("amountKopecks", amount) })
    suspend fun message(event: String, text: String, clientId: String) =
        send(HttpMethod.Post, "/events/$event/chat/messages", obj("text" to text, "clientId" to clientId))
    suspend fun activity(event: String, name: String, selected: Set<String>, id: String? = null) =
        send(if (id == null) HttpMethod.Post else HttpMethod.Put,
            "/events/$event/activities" + (id?.let { "/$it" } ?: ""), buildJsonObject {
            put("name", name)
            putJsonArray("participantIds") { selected.forEach { add(it) } }
        })
    suspend fun sponsor(event: String, person: String, sponsor: String?) {
        val path = "/events/$event/sponsorships/$person"
        if (sponsor == null) call(HttpMethod.Delete, path)
        else send(HttpMethod.Put, path, obj("sponsorId" to sponsor))
    }
    suspend fun updateProfile(user: String, first: String, last: String, login: String) =
        call(HttpMethod.Patch, "/users/$user", obj("firstName" to first, "lastName" to last, "login" to login).toString()).body<User>()
    suspend fun upload(event: String, request: UploadRequest, bytes: ByteArray, progress: (Int, Int) -> Unit) {
        val path = "/events/$event/documents"
        val upload = call(HttpMethod.Post, path, format.encodeToString(request)).body<Upload>()
        val count = (bytes.size + upload.partSize - 1) / upload.partSize
        if (upload.document.complete) return
        val received = upload.receivedParts.toSet()
        var completed = received.size
        progress(completed, count)
        for (index in 0 until count) {
            if (index in received) continue
            val start = index * upload.partSize
            val end = minOf(start + upload.partSize, bytes.size)
            send(HttpMethod.Put, "$path/${upload.document.id}/parts/$index", obj("base64" to Base64.encode(bytes, start, end)))
            progress(++completed, count)
        }
        call(HttpMethod.Post, "$path/${upload.document.id}/complete")
    }

    suspend fun document(event: String, document: String): ByteArray =
        call(HttpMethod.Get, "/events/$event/documents/$document/content").body()

    suspend fun deleteDocument(event: String, document: String) {
        call(HttpMethod.Delete, "/events/$event/documents/$document")
    }

}
