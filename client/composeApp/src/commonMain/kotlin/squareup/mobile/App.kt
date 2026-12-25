package squareup.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.uuid.Uuid

@Composable
fun SquareUpApp(
    serverAddress: String,
    initialTheme: String,
    saveTheme: (String) -> Unit,
    backHandler: @Composable (Boolean, () -> Unit) -> Unit = { _, _ -> },
    authorizeConnection: (String, (Boolean) -> Unit) -> Unit = { _, complete -> complete(true) },
    readSavedSession: (String) -> String? = { null },
    writeSavedSession: (String, String?) -> Unit = { _, _ -> }
) {
    val scope = rememberCoroutineScope()
    val state = remember { AppState(scope, serverAddress, initialTheme, saveTheme, readSavedSession, writeSavedSession) }
    LaunchedEffect(state) { state.restoreSession() }
    DisposableEffect(state) { onDispose { state.close() } }
    val notice = state.pendingNotice
    LaunchedEffect(notice, state.busy, state.reauthenticate) {
        if (notice != null && !state.busy && !state.reauthenticate) {
            delay(2400)
            state.notice = null
        }
    }
    backHandler(state.user != null && state.page != Page.HOME, state::back)

    SquareTheme(state.theme) {
        val p = LocalPalette.current
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().background(p.background)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .imePadding()
            ) {
                val user = state.user
                Header(state, user)
                if (user != null && (state.page == Page.HOME || state.page == Page.CALCULATIONS)) {
                    BalanceCard(state, user)
                }
                Feedback(state)
                val navigationVisible = user != null &&
                    state.page in setOf(Page.HOME, Page.EVENT, Page.CALCULATIONS, Page.PROFILE) &&
                    WindowInsets.ime.getBottom(LocalDensity.current) == 0
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val section = if (state.page == Page.EVENT) state.tab else null
                    CompositionLocalProvider(LocalNavigationVisible provides navigationVisible) {
                        key(user?.id, state.page, section) {
                            if (user == null) AccountScreen(state, authorizeConnection)
                            else when (state.page) {
                                Page.HOME, Page.CALCULATIONS -> Overview(state, user)
                                Page.PROFILE -> Profile(state, user)
                                Page.EVENT_FORM -> EventForm(state)
                                else -> state.current?.let { EventPages(state, it, user) }
                            }
                        }
                    }
                }
                if (navigationVisible) Navigation(state)
            }
            if (state.busy && !state.reauthenticate) {
                LoadingStatus(state.progress, Modifier.align(Alignment.Center))
            } else if (notice != null && !state.reauthenticate && state.confirm == null) {
                Surface(
                    Modifier.align(Alignment.Center).padding(horizontal = 24.dp).widthIn(max = 360.dp),
                    shape = Corner, color = p.bar, contentColor = BarText, shadowElevation = 6.dp
                ) {
                    Text(notice.text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        state.confirm?.let { confirm ->
            Modal(confirm.title, { Text(confirm.description) }, {
                Action(confirm.confirmLabel, {
                    state.confirm = null
                    confirm.action()
                }, enabled = if (state.page == Page.PROFILE) !state.busy else state.canWrite, accent = true)
                Action(confirm.cancelLabel, { state.confirm = null }, primary = false)
            }, { state.confirm = null })
        }
        if (state.reauthenticate) ResumeSession(state)
    }
}

@Composable
private fun Header(state: AppState, user: User?) {
    val p = LocalPalette.current
    val root = state.page in setOf(Page.HOME, Page.PROFILE, Page.CALCULATIONS) || user == null
    val foreground = BarText
    Row(
        Modifier.fillMaxWidth().background(p.bar)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (root) {
            val title = when (state.page) {
                Page.PROFILE -> "Профиль"
                else -> "сочтёмся."
            }
            Text(title, Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.headlineMedium, color = foreground)
        } else {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(Corner)
                    .clickable(enabled = !state.busy, role = Role.Button, onClick = state::back).padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIcon(Glyph.BACK, foreground, 20)
                Spacer(Modifier.width(4.dp))
                val label = when (state.page) {
                    Page.EVENT -> "События"
                    Page.EVENT_FORM -> if (state.editEvent) state.current?.event?.name else "События"
                    Page.UPLOAD -> "Документы"
                    Page.CORRECTION -> "Расчёт"
                    else -> state.current?.event?.name
                }
                Text(label ?: "Назад", color = foreground, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
        if (user != null) {
            IconButtonFor(Glyph.REFRESH, "Обновить", state::refresh, foreground, !state.busy && !state.reauthenticate)
            if (state.page == Page.EVENT) EventMenu(state, foreground)
        }
    }
}

@Composable
internal fun IconButtonFor(icon: Glyph, label: String, onClick: () -> Unit, color: Color = LocalPalette.current.text, enabled: Boolean = true) {
    Box(
        Modifier.size(48.dp).clip(Corner).semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { AppIcon(icon, color) }
}

@Composable
private fun Navigation(state: AppState) {
    val p = LocalPalette.current
    val active = if (state.page == Page.EVENT) Page.HOME else state.page
    Row(
        Modifier.fillMaxWidth().background(p.bar)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val pages = listOf(Triple(Page.HOME, Glyph.EVENTS, "События"), Triple(Page.CALCULATIONS, Glyph.CALCULATIONS, "Расчёты"), Triple(Page.PROFILE, Glyph.PROFILE, "Профиль"))
        for ((page, icon, title) in pages) {
            val selected = active == page
            val foreground = if (selected) LightPalette.text else BarText
            Column(
                Modifier.weight(1f).heightIn(min = 58.dp).clip(Corner)
                    .background(if (selected) SelectedNavigationBackground else Color.Transparent)
                    .clickable(enabled = !state.busy, role = Role.Tab) { state.navigate(page) }
                    .padding(vertical = 7.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
            ) {
                AppIcon(icon, foreground)
                Text(title, color = foreground, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun LoadingStatus(progress: String?, modifier: Modifier = Modifier) {
    Surface(modifier, shape = Corner, color = LocalPalette.current.bar, shadowElevation = 6.dp) {
        Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                modifier = Modifier.size(36.dp).semantics {
                    contentDescription = progress ?: "Загрузка"
                    liveRegion = LiveRegionMode.Polite
                },
                color = BarText
            )
        }
    }
}

@Composable
private fun Feedback(state: AppState) {
    val error = state.error
    if (error != null && !state.reauthenticate) {
        val p = LocalPalette.current
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(Corner)
                .background(p.accent).padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(error, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = LightPalette.text)
            IconButtonFor(Glyph.CLOSE, "Закрыть сообщение", { state.error = null }, LightPalette.text)
        }
    }
    if (state.uncertain && state.user != null) {
        Text(
            "Результат сохранения неизвестен. Обновите данные и проверьте, сохранилась ли запись.",
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun AccountScreen(state: AppState, authorizeConnection: (String, (Boolean) -> Unit) -> Unit) {
    var register by rememberSaveable { mutableStateOf(false) }
    var login by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var id by rememberSaveable { mutableStateOf("") }
    var attempted by remember { mutableStateOf(false) }
    val loginError = required(login, "Введите логин")
    val passwordError = required(password, "Введите пароль")
        ?: "Допустимая длина пароля от 15 до 128 символов".takeIf { register && password.length !in 15..128 }
    val idError = uuidError(id)
    val emailError = "Введите email в формате name@example.ru".takeIf { !email.trim().matches(Regex("[^\\s@]+@[^\\s@.]+(?:\\.[^\\s@.]+)+")) }
    val enabled = !state.busy
    val focus = LocalFocusManager.current
    fun connect(request: () -> Unit) {
        focus.clearFocus()
        authorizeConnection(state.address) { allowed ->
            if (allowed) request()
            else state.error = "Разрешите доступ к локальной сети для подключения к серверу."
        }
    }

    Screen(
        title = if (register) "Регистрация" else "Вход",
        actions = {
            Action(if (register) "Создать аккаунт" else "Войти", {
                attempted = true
                if (loginError == null && passwordError == null) {
                    if (!register) connect { state.login(login.trim(), password) }
                    else if (idError == null && emailError == null) connect {
                        state.register(id.trim(), email.trim(), login.trim(), password) {
                            password = ""
                            register = false
                            attempted = false
                        }
                    }
                }
            }, enabled = enabled && (!register || !state.uncertain), accent = true)
            Action(if (register) "У меня есть аккаунт" else "Зарегистрироваться", {
                focus.clearFocus()
                if (state.uncertain) state.clearRegistrationUncertainty()
                else { state.error = null; state.notice = null }
                register = !register
                attempted = false
            }, enabled = enabled, primary = false)
        }
    ) {
        Field("Логин", login, { login = it }, error = loginError.takeIf { attempted }, enabled = enabled, keyboard = KeyboardType.Ascii)
        if (register) {
            Field("ID участника", id, { id = it }, placeholder = "ID от администратора", error = idError.takeIf { attempted }, enabled = enabled, keyboard = KeyboardType.Ascii)
            Field("Почта", email, { email = it }, error = emailError.takeIf { attempted }, enabled = enabled, keyboard = KeyboardType.Email)
        }
        Field("Пароль", password, { password = it }, error = passwordError.takeIf { attempted }, password = true, enabled = enabled)
    }
}

@Composable
private fun ResumeSession(state: AppState) {
    var password by remember { mutableStateOf("") }
    var attempted by remember { mutableStateOf(false) }
    Modal("Повторный вход", {
        Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
            Text("Сессия истекла. Войдите как ${state.user?.login}, чтобы продолжить.")
            Box(Modifier.fillMaxWidth()) {
                Field("Пароль", password, { password = it }, error = required(password, "Введите пароль").takeIf { attempted }, password = true, enabled = !state.busy)
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
            }
            state.error?.let { FormError(it) }
        }
    }, {
        Action("Войти", {
            attempted = true
            if (password.isNotBlank()) state.resumeSession(password)
        }, enabled = !state.busy, accent = true)
        Action("Выйти", state::clearSession, enabled = !state.busy, primary = false)
    })
}

@Composable
internal fun Modal(title: String, body: @Composable () -> Unit, actions: @Composable ColumnScope.() -> Unit, dismiss: () -> Unit = {}) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Section(title) },
        text = body,
        confirmButton = { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Gap), content = actions) },
        shape = Corner,
        containerColor = LocalPalette.current.surface,
        textContentColor = LocalPalette.current.text
    )
}

@Composable
private fun BalanceCard(state: AppState, user: User) {
    val balance = if (state.eventsLoaded) overviewBalance(state.events, state.balances, user.participantId) else null
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Block(color = p.secondary, shadow = true) {
                ValueRow("Ваш баланс", balance?.let { money(it.net, true) } ?: "…", MaterialTheme.typography.titleMedium, MaterialTheme.typography.displaySmall)
                ValueRow("Вам должны", balance?.let { money(it.receivable) } ?: "…")
                ValueRow("Вы должны", balance?.let { money(it.payable) } ?: "…")
            }
        }
    }
}

@Composable
private fun Overview(state: AppState, user: User) {
    val items = state.events
    val home = state.page == Page.HOME
    Screen(
        title = if (home) "Мои события" else "Расчёты по событиям",
        actions = if (home) {{
            Action("Создать событие", {
                state.editEvent = false
                state.page = Page.EVENT_FORM
            }, enabled = state.canWrite, icon = Glyph.PLUS, accent = true)
        }} else null
    ) {
        if (items.isEmpty() && state.eventsLoaded) Empty("Событий пока нет")
        for (event in items) {
            val balance = state.balances[event.id]?.eventBalance(event, user.participantId)
            SummaryRow(
                event.name, "Участников: ${event.participantIds.size}", balance?.amountText,
                balance?.label, state.busy
            ) {
                state.openEvent(event.id, destination = if (home) Page.EVENT else Page.EVENT_CALCULATION)
            }
        }
    }
}

@Composable
private fun Profile(state: AppState, user: User) {
    val draft = state.profileDraft ?: ProfileDraft(user)
    var attempted by remember { mutableStateOf(false) }
    val firstError = required(draft.first, "Введите имя")
    val lastError = required(draft.last, "Введите фамилию")
    val loginError = required(draft.login, "Введите логин")
    val themes = mapOf("SYSTEM" to "Системная", "LIGHT" to "Светлая", "DARK" to "Тёмная")
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    Screen(
        actions = {
            Action("Сохранить профиль", {
                attempted = true
                if (firstError == null && lastError == null && loginError == null) {
                    focus.clearFocus()
                    val saved = draft.trimmed()
                    state.saveProfile(saved.first, saved.last, saved.login)
                }
            }, enabled = state.canWrite && state.profileChanged, accent = true)
            Action("Выйти", state::logout, enabled = !state.busy, primary = false)
        }
    ) {
        Field("Имя", draft.first, { state.profileDraft = draft.copy(first = it) }, error = firstError.takeIf { attempted }, enabled = !state.busy)
        Field("Фамилия", draft.last, { state.profileDraft = draft.copy(last = it) }, error = lastError.takeIf { attempted }, enabled = !state.busy)
        Field("Логин", draft.login, { state.profileDraft = draft.copy(login = it) }, error = loginError.takeIf { attempted }, enabled = !state.busy)
        Block {
            Text("Почта", style = MaterialTheme.typography.titleSmall)
            Text(user.email, style = MaterialTheme.typography.bodyLarge)
        }
        Block {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("ID участника", style = MaterialTheme.typography.titleSmall)
                    Text(user.participantId, style = MaterialTheme.typography.bodyMedium)
                }
                IconButtonFor(Glyph.COPY, "Скопировать ID участника", {
                    clipboard.setText(AnnotatedString(user.participantId))
                    state.notice = "ID скопирован"
                })
            }
        }
        Choice("Тема", state.theme, themes.keys.toList(), { themes.getValue(it) }, state::selectTheme)
    }
}

@Composable
internal fun SummaryRow(title: String, subtitle: String, amount: String? = null, caption: String? = null, busy: Boolean = false, onClick: (() -> Unit)? = null) {
    Block(onClick = onClick, enabled = !busy) {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle.isNotBlank()) Muted(subtitle)
            }
            if (amount != null || caption != null) {
                Column(horizontalAlignment = Alignment.End) {
                    if (amount != null) MoneyText(amount)
                    if (caption != null) Text(caption, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
internal fun Heading(text: String) = Text(text, style = MaterialTheme.typography.headlineLarge)

@Composable
internal fun Empty(text: String) = Block { Muted(text) }

@Composable
internal fun FormError(text: String) = Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

internal fun required(value: String, message: String): String? = message.takeIf { value.isBlank() }

internal fun uuidError(value: String): String? = "Введите ID вида 12345678-1234-1234-1234-123456789abc"
    .takeIf { Uuid.parseOrNull(value.trim()) == null }
