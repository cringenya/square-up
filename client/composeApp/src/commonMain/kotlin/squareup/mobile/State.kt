package squareup.mobile

import androidx.compose.runtime.*
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.serialization.ContentConvertException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException

enum class Page { HOME, CALCULATIONS, PROFILE, EVENT, EXPENSE, EVENT_FORM, PARTICIPANT, ACTIVITY, SPONSOR, HISTORY, CORRECTION, EVENT_CALCULATION, EXPENSE_DETAIL, DOCUMENTS, UPLOAD }
enum class EventTab(val title: String) { EXPENSES("Расходы"), PEOPLE("Участники"), CHAT("Чат") }

data class ProfileDraft(val first: String, val last: String, val login: String) {
    constructor(user: User) : this(user.firstName, user.lastName, user.login)

    fun trimmed() = ProfileDraft(first.trim(), last.trim(), login.trim())
}

class AppState(
    private val scope: CoroutineScope,
    serverAddress: String,
    initialTheme: String,
    private val persistTheme: (String) -> Unit,
    private val readSavedSession: (String) -> String?,
    private val writeSavedSession: (String, String?) -> Unit
) {
    val address = normalizeAddress(serverAddress).orEmpty()
    var theme by mutableStateOf(initialTheme)
        private set
    var user by mutableStateOf<User?>(null)
        private set
    var events by mutableStateOf<List<Event>>(emptyList())
        private set
    var eventsLoaded by mutableStateOf(false)
        private set
    var balances by mutableStateOf<Map<String, Calculation>>(emptyMap())
        private set
    var current by mutableStateOf<EventData?>(null)
        private set
    var page by mutableStateOf(Page.HOME)
    var tab by mutableStateOf(EventTab.EXPENSES)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    class Notice(val text: String)

    var pendingNotice by mutableStateOf<Notice?>(null)
        private set
    var notice: String?
        get() = pendingNotice?.text
        set(value) { pendingNotice = value?.let(::Notice) }
    var profileDraft by mutableStateOf<ProfileDraft?>(null)
    val profileChanged get() = user?.let { actor -> profileDraft?.trimmed()?.let { it != ProfileDraft(actor) } } == true
    var uncertain by mutableStateOf(false)
        private set
    var editExpense by mutableStateOf<Expense?>(null)
    var reauthenticate by mutableStateOf(false)
        private set
    var progress by mutableStateOf<String?>(null)
        private set
    var historyId by mutableStateOf<String?>(null)
        private set
    var editPerson by mutableStateOf<Person?>(null)
    var editActivity by mutableStateOf<Activity?>(null)
    var editEvent by mutableStateOf(false)
    var editTransfer by mutableStateOf<Transfer?>(null)
    var revisions by mutableStateOf<List<Revision>>(emptyList())
        private set
    var confirm by mutableStateOf<Confirmation?>(null)
    val canWrite get() = !busy && !uncertain && !reauthenticate
    private var api: Api? = null

    data class Confirmation(
        val title: String,
        val description: String,
        val confirmLabel: String = "Подтвердить",
        val cancelLabel: String = "Отмена",
        val action: () -> Unit
    )

    fun selectTheme(value: String) {
        theme = value
        persistTheme(value)
    }

    private fun execute(mutation: Boolean = false, block: suspend () -> Unit) {
        if (busy || (mutation && (uncertain || reauthenticate))) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: RequestFailure) {
                error = e.message
                if (e.status == 401 && user != null && !reauthenticate) expireSession()
                if (mutation && e.status >= 500) uncertain = true
            } catch (e: Exception) {
                println("Square Up request failed: ${e::class.simpleName}")
                error = when {
                    e is HttpRequestTimeoutException || e is ConnectTimeoutException || e is SocketTimeoutException ->
                        "Сервер не ответил вовремя. Проверьте подключение и попробуйте снова."
                    e is ContentConvertException || e is NoTransformationFoundException || e is SerializationException ->
                        "Не удалось прочитать ответ сервера. Попробуйте позже."
                    e is IOException -> "Не удалось подключиться к серверу. Проверьте подключение."
                    else -> "Не удалось выполнить запрос. Попробуйте позже."
                }
                if (mutation) uncertain = true
            } finally {
                progress = null
                busy = false
            }
        }
    }

    private fun connect(): Api {
        if (address.isEmpty()) throw RequestFailure(503, "Сервер недоступен. Попробуйте позже.")
        api?.close()
        return Api(address).also { api = it }
    }

    fun login(login: String, password: String) {
        execute {
            user = signIn(login, password)
            page = Page.HOME
            uncertain = false
            loadHome()
        }
    }

    private suspend fun signIn(login: String, password: String): User {
        val connection = connect()
        val profile = connection.login(login, password)
        writeSavedSession(address, connection.savedSession())
        return profile
    }

    fun restoreSession() {
        if (address.isEmpty() || user != null) return
        val savedCookie = readSavedSession(address) ?: return
        execute {
            user = try {
                connect().restoreSession(savedCookie)
            } catch (e: RequestFailure) {
                if (e.status != 401) throw e
                clearSession()
                return@execute
            }
            loadHome()
        }
    }

    fun register(id: String, email: String, login: String, password: String, done: () -> Unit) {
        execute(true) {
            connect().register(id, email, login, password)
            notice = "Аккаунт создан. Теперь войдите."
            done()
        }
    }

    private fun expireSession() {
        writeSavedSession(address, null)
        reauthenticate = true
        error = "Сессия истекла. Войдите снова, чтобы продолжить."
    }

    fun resumeSession(password: String) {
        val actor = user ?: return
        execute {
            user = signIn(actor.login, password)
            reauthenticate = false
            notice = "Сессия восстановлена"
        }
    }

    fun logout() {
        if (busy || confirmProfileExit(::logout)) return
        execute {
            requireApi().logout()
            clearSession()
        }
    }

    fun clearSession() {
        writeSavedSession(address, null)
        api?.close()
        api = null
        user = null
        profileDraft = null
        events = emptyList()
        eventsLoaded = false
        balances = emptyMap()
        current = null
        selectedEventId = null
        editExpense = null
        editActivity = null
        editPerson = null
        editTransfer = null
        historyId = null
        revisions = emptyList()
        confirm = null
        reauthenticate = false
        uncertain = false
        page = Page.HOME
        error = null
        notice = null
    }

    fun close() { api?.close() }

    private fun requireApi() = checkNotNull(api)

    private suspend fun loadHome() {
        val a = requireApi()
        events = a.events()
        eventsLoaded = true
        balances = balances.filterKeys { id -> events.any { it.id == id } }
        val updated = mutableMapOf<String, Calculation>()
        for (event in events) {
            updated[event.id] = a.calculation(event.id)
        }
        balances = updated
    }

    private suspend fun loadEvent(id: String) {
        val data = requireApi().event(id)
        current = data
        balances = balances + (id to data.calculation)
    }

    fun navigate(target: Page) {
        if (busy || (target != page && confirmProfileExit { navigate(target) })) return
        page = target
        error = null
        notice = null
        if (target == Page.HOME || target == Page.CALCULATIONS) refresh()
        if (target == Page.PROFILE) execute { user = requireApi().me() }
    }

    fun openEvent(id: String, selectedTab: EventTab = EventTab.EXPENSES, destination: Page = Page.EVENT) {
        if (busy) return
        current = null
        page = destination
        tab = selectedTab
        selectedEventId = id
        execute { loadEvent(id) }
    }

    private var selectedEventId: String? = null

    fun refresh() {
        if (user == null) return
        execute {
            when (page) {
                Page.HOME, Page.CALCULATIONS -> loadHome()
                Page.PROFILE -> user = requireApi().me()
                Page.HISTORY -> {
                    val event = selectedEventId
                    val expense = historyId
                    if (event != null && expense != null) revisions = requireApi().history(event, expense)
                }
                else -> {
                    val id = current?.event?.id ?: selectedEventId
                    if (page == Page.EVENT_FORM && !editEvent) loadHome()
                    else if (id != null) loadEvent(id) else loadHome()
                }
            }
            if (uncertain) {
                uncertain = false
                notice = "Данные обновлены. Проверьте результат предыдущего запроса перед повтором."
            }
        }
    }

    fun clearRegistrationUncertainty() {
        uncertain = false
        error = null
        notice = "Перед повторной регистрацией попробуйте войти с указанными данными."
    }

    fun saveEvent(name: String) {
        val actor = user ?: return
        val id = current?.event?.id
        if (editEvent && id != null) change("Название сохранено", Page.EVENT) { renameEvent(id, name) }
        else execute(true) {
            val created = requireApi().createEvent(name, actor.participantId)
            selectedEventId = created.id
            current = null
            page = Page.EVENT
            tab = EventTab.EXPENSES
            notice = "Событие создано"
            reloadAfterMutation(created.id)
        }
    }

    fun change(message: String, target: Page = Page.EVENT, action: suspend Api.() -> Unit) {
        execute(true) {
            requireApi().action()
            page = target
            notice = message
            if (target == Page.HOME) {
                current = null
                selectedEventId = null
            }
            reloadAfterMutation(if (target == Page.HOME) null else current?.event?.id)
        }
    }

    private suspend fun reloadAfterMutation(eventId: String?) {
        try {
            if (eventId != null) loadEvent(eventId)
            else loadHome()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is RequestFailure && e.status == 401) expireSession()
            else error = "Изменение сохранено. Нажмите «Обновить», чтобы перечитать данные."
        }
    }

    fun saveProfile(first: String, last: String, loginName: String) {
        val actor = user ?: return
        if (!profileChanged) return
        execute(true) {
            user = requireApi().updateProfile(actor.id, first, last, loginName)
            profileDraft = null
            notice = "Профиль сохранён"
        }
    }

    fun showHistory(expense: String) {
        val id = current?.event?.id ?: return
        revisions = emptyList()
        historyId = expense
        page = Page.HISTORY
        execute { revisions = requireApi().history(id, expense) }
    }

    fun sendMessage(text: String, clientId: String, done: () -> Unit) {
        val eventId = current?.event?.id ?: return
        execute(true) {
            requireApi().message(eventId, text, clientId)
            done()
            reloadAfterMutation(eventId)
        }
    }

    fun upload(request: UploadRequest, bytes: ByteArray) {
        val event = current?.event?.id ?: return
        change("Документ загружен", Page.DOCUMENTS) {
            upload(event, request, bytes) { sent, total -> progress = "Загружено частей: $sent из $total" }
        }
    }

    fun download(document: Document, onDownload: (ByteArray) -> Unit) {
        val event = current?.event?.id ?: return
        execute { onDownload(requireApi().document(event, document.id)) }
    }

    fun back() {
        if (busy || confirmProfileExit(::back)) return
        val previous = page
        error = null
        notice = null
        page = when (page) {
            Page.EVENT -> Page.HOME
            Page.EVENT_FORM -> if (editEvent) Page.EVENT else Page.HOME
            Page.HISTORY -> if (current?.expenses?.any { it.id == historyId } == true && editExpense?.id == historyId) Page.EXPENSE_DETAIL else Page.EVENT
            Page.EXPENSE -> if (editExpense == null) Page.EVENT else Page.EXPENSE_DETAIL
            Page.CORRECTION -> Page.EVENT_CALCULATION
            Page.UPLOAD -> Page.DOCUMENTS
            Page.PARTICIPANT, Page.ACTIVITY, Page.SPONSOR, Page.EVENT_CALCULATION, Page.EXPENSE_DETAIL, Page.DOCUMENTS -> Page.EVENT
            else -> Page.HOME
        }
        if (page == Page.HOME && previous != Page.HOME) refresh()
    }

    private fun confirmProfileExit(action: () -> Unit): Boolean {
        if (page != Page.PROFILE) return false
        if (!profileChanged) {
            profileDraft = null
            return false
        }
        confirm = Confirmation(
            "Уйти без сохранения?",
            "Изменения пропадут. Нажмите «Остаться», чтобы сохранить профиль.",
            confirmLabel = "Уйти без сохранения",
            cancelLabel = "Остаться"
        ) {
            profileDraft = null
            action()
        }
        return true
    }
}
