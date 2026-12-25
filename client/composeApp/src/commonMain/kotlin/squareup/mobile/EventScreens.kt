package squareup.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Composable
internal fun EventMenu(state: AppState, foreground: Color) {
    val event = state.current ?: return
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButtonFor(Glyph.MORE, "Меню события", { expanded = true }, foreground, !state.busy)
        DropdownMenu(expanded, { expanded = false }, shape = Corner, containerColor = LocalPalette.current.surface) {
            MenuItem("Переименовать", state.canWrite) {
                expanded = false
                state.editEvent = true
                state.page = Page.EVENT_FORM
            }
            MenuItem("Документы") { expanded = false; state.page = Page.DOCUMENTS }
            MenuItem("Удалить событие", state.canWrite) {
                expanded = false
                state.confirm = AppState.Confirmation(
                    "Удалить событие?",
                    "Событие «${event.event.name}» будет удалено. Если в нём остались расходы, сервер отклонит удаление."
                ) { state.change("Событие удалено", Page.HOME) { deleteEvent(event.event.id) } }
            }
        }
    }
}

@Composable
internal fun MenuItem(label: String, enabled: Boolean = true, click: () -> Unit) =
    DropdownMenuItem(text = { Text(label, style = MaterialTheme.typography.bodyLarge) }, onClick = click, enabled = enabled)

@Composable
internal fun EventPages(state: AppState, data: EventData, user: User) {
    when (state.page) {
        Page.EVENT -> EventScreen(state, data, user)
        Page.EXPENSE -> ExpenseForm(state, data, user)
        Page.EXPENSE_DETAIL -> ExpenseDetail(state, data)
        Page.PARTICIPANT -> ParticipantForm(state, data)
        Page.ACTIVITY -> ActivityForm(state, data)
        Page.SPONSOR -> SponsorForm(state, data)
        Page.HISTORY -> ExpenseHistory(state, data)
        Page.EVENT_CALCULATION -> CalculationScreen(state, data, user)
        Page.CORRECTION -> CorrectionForm(state, data)
        Page.DOCUMENTS -> DocumentsScreen(state, data)
        Page.UPLOAD -> UploadScreen(state, data)
        else -> Unit
    }
}

@Composable
private fun EventScreen(state: AppState, data: EventData, user: User) {
    val tabs: @Composable ColumnScope.() -> Unit = {
        val p = LocalPalette.current
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (tab in EventTab.entries) {
                val selected = state.tab == tab
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(Corner)
                        .background(if (selected) p.secondary else p.background)
                        .selectable(selected, enabled = !state.busy, role = Role.Tab) { state.tab = tab }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(tab.title, style = if (selected) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    when (state.tab) {
        EventTab.EXPENSES -> Screen(title = data.event.name, top = tabs, actions = {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                Action("Расход", {
                    state.editExpense = null
                    state.page = Page.EXPENSE
                }, Modifier.weight(1f).fillMaxHeight(), enabled = state.canWrite && data.people.isNotEmpty(), icon = Glyph.PLUS, accent = true)
                Action("Расчёт", { state.page = Page.EVENT_CALCULATION }, Modifier.weight(1f), enabled = !state.busy, primary = false)
            }
        }) {
            val balance = data.calculation.eventBalance(data.event, user.participantId)
            Block {
                ValueRow("Всего расходов", money(data.expenses.sumOf { it.amountKopecks }))
                val amount = balance.amountText
                if (amount == null) Muted(balance.label)
                else ValueRow(balance.label, amount)
            }
            Expenses(state, data)
        }
        EventTab.PEOPLE -> Screen(title = data.event.name, top = tabs, actions = {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                Action("Создать подсобытие", {
                    state.editActivity = null
                    state.page = Page.ACTIVITY
                }, Modifier.weight(1f).fillMaxHeight(), enabled = state.canWrite && data.people.isNotEmpty(), primary = false)
                Action("Спонсорство", { state.page = Page.SPONSOR }, Modifier.weight(1f).fillMaxHeight(), enabled = state.canWrite && data.people.isNotEmpty(), primary = false)
            }
            Action("Добавить участника", {
                state.editPerson = null
                state.page = Page.PARTICIPANT
            }, enabled = state.canWrite, icon = Glyph.PLUS, accent = true)
        }) { Participants(state, data, user) }
        EventTab.CHAT -> Chat(state, data, tabs)
    }
}

@Composable
private fun Expenses(state: AppState, data: EventData) {
    if (data.expenses.isEmpty()) Empty("В событии пока нет расходов.")
    for (expense in data.expenses.asReversed()) {
        SummaryRow(
            expense.name, "Оплатил(а): ${data.person(expense.payerId)}", money(expense.amountKopecks),
            "Долей: ${expense.shares.size}", state.busy
        ) {
            state.editExpense = expense
            state.page = Page.EXPENSE_DETAIL
        }
    }
    Spacer(Modifier.height(3.dp))
    SummaryRow("Документы", "Файлов: ${data.documents.size}", busy = state.busy) { state.page = Page.DOCUMENTS }
}

@Composable
private fun Participants(state: AppState, data: EventData, user: User) {
    val clipboard = LocalClipboardManager.current
    val canCopyIds = user.role == "ADMIN" || data.people.any { it.id == user.participantId && it.organizer } ||
        data.people.singleOrNull { it.registered }?.id == user.participantId
    if (data.people.isEmpty()) Empty("В событии пока нет участников.")
    for (person in data.people) {
        var menu by remember(person.id) { mutableStateOf(false) }
        val sponsorship = data.sponsors.firstOrNull { it.participantId == person.id }
        Block {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(person.name, style = MaterialTheme.typography.titleMedium)
                    when {
                        sponsorship != null -> Muted("Доли оплачивает ${data.person(sponsorship.sponsorId)}")
                        person.id == user.participantId -> Muted("Вы")
                        !person.registered -> Muted("Гость")
                    }
                }
                Box {
                    IconButtonFor(Glyph.MORE, "Действия для ${person.name}", { menu = true }, enabled = !state.busy)
                    DropdownMenu(menu, { menu = false }, shape = Corner, containerColor = LocalPalette.current.surface) {
                        if (canCopyIds) MenuItem("Скопировать ID участника") {
                            menu = false
                            clipboard.setText(AnnotatedString(person.id))
                            state.notice = "ID скопирован"
                        }
                        if (user.role == "ADMIN") MenuItem("Изменить имя", state.canWrite) {
                            menu = false
                            state.editPerson = person
                            state.page = Page.PARTICIPANT
                        }
                        MenuItem("Исключить из события", state.canWrite) {
                            menu = false
                            state.confirm = AppState.Confirmation("Исключить участника?", "${person.name} потеряет доступ к новому содержимому события. Доли в прежних расходах сохранятся.") {
                                val target = if (person.id == user.participantId && user.role != "ADMIN") Page.HOME else Page.EVENT
                                state.change("Участник исключён", target) { removeParticipant(data.event.id, person.id) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (data.activities.isNotEmpty()) {
        Section("Подсобытия")
        data.activities.forEach { activity ->
            SummaryRow(activity.name, "Участников: ${activity.participantIds.size}", busy = !state.canWrite) {
                state.editActivity = activity
                state.page = Page.ACTIVITY
            }
        }
    }
}

@Composable
private fun Chat(state: AppState, data: EventData, tabs: @Composable ColumnScope.() -> Unit) {
    var text by rememberSaveable(data.event.id) { mutableStateOf("") }
    var sentText by remember { mutableStateOf("") }
    var messageId by remember { mutableStateOf("") }
    var attempted by remember { mutableStateOf(false) }
    val error = when {
        text.isBlank() -> "Введите сообщение"
        text.trim().length > 4000 -> "Максимум 4 000 символов"
        else -> null
    }
    val focus = LocalFocusManager.current
    val entries = remember(data.chat) { data.chat.sortedByDescending { parseTimestamp(it.at) } }
    Screen(title = data.event.name, top = tabs, actions = {
        Field("Сообщение", text, { text = it }, placeholder = "Написать сообщение", error = error.takeIf { attempted }, enabled = !state.busy, singleLine = false)
        Action("Отправить сообщение", {
            attempted = true
            if (error == null) {
                focus.clearFocus()
                val submitted = text.trim()
                if (submitted != sentText) {
                    sentText = submitted
                    messageId = Uuid.random().toString()
                }
                state.sendMessage(submitted, messageId) {
                    text = ""
                    sentText = ""
                    attempted = false
                }
            }
        }, enabled = state.canWrite, accent = true)
    }) {
        if (entries.isEmpty()) Empty("Сообщений пока нет")
        for (entry in entries) {
            val expense = data.expenses.firstOrNull { it.id == entry.referenceId }
            val doc = data.documents.firstOrNull { it.id == entry.referenceId }
            val label = when (entry.type) {
                "EXPENSE" -> "Добавлен расход"
                "EXPENSE_UPDATED" -> "Изменён расход"
                "EXPENSE_CANCELLED" -> "Расход удалён"
                "DOCUMENT" -> "Добавлен документ"
                else -> null
            }
            Block(enabled = !state.busy, onClick = when {
                expense != null -> {
                    { state.editExpense = expense; state.page = Page.EXPENSE_DETAIL }
                }
                doc != null -> {
                    { state.page = Page.DOCUMENTS }
                }
                label in setOf("Добавлен расход", "Изменён расход", "Расход удалён") && entry.referenceId != null -> {
                    { state.showHistory(entry.referenceId) }
                }
                else -> null
            }) {
                Text(data.person(entry.authorId), style = MaterialTheme.typography.titleSmall)
                Text(entry.text ?: listOfNotNull(label, expense?.name ?: doc?.name).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                entry.at.displayTime()?.let { Muted(it) }
            }
        }
    }
}

@Composable
private fun ExpenseDetail(state: AppState, data: EventData) {
    val id = state.editExpense?.id ?: return
    val expense = data.expenses.firstOrNull { it.id == id }
    if (expense == null) {
        Screen(title = "Расход", actions = {
            Action("Посмотреть историю", { state.showHistory(id) }, enabled = !state.busy, primary = false)
        }) { Empty("Расход больше не доступен") }
        return
    }

    Screen(title = expense.name, actions = {
        Action("Изменить расход", { state.editExpense = expense; state.page = Page.EXPENSE }, enabled = state.canWrite, accent = true)
        Action("История изменений", { state.showHistory(expense.id) }, enabled = !state.busy, primary = false)
        Action("Удалить расход", {
            state.confirm = AppState.Confirmation("Удалить расход?", "Расход «${expense.name}» уйдёт из списка. Запись об удалении сохранится в истории.") {
                state.change("Расход удалён") { deleteExpense(expense) }
            }
        }, enabled = state.canWrite, primary = false)
    }) {
        Block {
            Text("Оплатил(а)", style = MaterialTheme.typography.titleSmall)
            ValueRow(data.person(expense.payerId), money(expense.amountKopecks))
            Muted("Добавил(а): ${data.person(expense.authorId)}")
            data.activities.firstOrNull { it.id == expense.activityId }?.let { Muted("Подсобытие: ${it.name}") }
        }
        Section("Доли")
        val responsibleByParticipant = data.calculation.details.filter { it.expenseId == expense.id }
            .associate { it.participantId to it.responsibleParticipantId }
        val sharesByPayer = expense.shares.entries.groupBy { (id, _) -> responsibleByParticipant[id] ?: id }
        for ((payer, shares) in sharesByPayer) {
            Block {
                ValueRow(data.person(payer), money(shares.sumOf { it.value }), MaterialTheme.typography.titleMedium)
                if (shares.size > 1 || shares.first().key != payer) {
                    for ((participant, share) in shares) {
                        ValueRow(data.person(participant), money(share), MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpenseHistory(state: AppState, data: EventData) {
    Screen(title = "История расхода") {
        if (!state.busy && state.revisions.isEmpty() && state.error == null) Empty("Изменений пока нет.")
        for (revision in state.revisions.asReversed()) {
            val action = when (revision.action) {
                "CREATED" -> "Создан"
                "UPDATED" -> "Изменён"
                "CANCELLED" -> "Удалён"
                else -> "Исходная запись"
            }
            val snapshot = revision.expense
            Block {
                Text("$action · ${snapshot.name}", style = MaterialTheme.typography.titleMedium)
                Muted(listOfNotNull(revision.at?.displayTime(), data.person(revision.editorId)).joinToString(" · "))
                Text("Оплатил(а)", style = MaterialTheme.typography.titleSmall)
                ValueRow(data.person(snapshot.payerId), money(snapshot.amountKopecks))
                if (snapshot.shares.isNotEmpty()) Text("Доли", style = MaterialTheme.typography.titleSmall)
                snapshot.shares.forEach { (id, share) -> ValueRow(data.person(id), money(share)) }
            }
        }
    }
}

@Composable
private fun CalculationScreen(state: AppState, data: EventData, user: User) {
    val calculation = data.calculation
    Screen(
        title = "Расчёт",
        actions = if (calculation.transfers.isNotEmpty()) {{
            Action("Зафиксировать расчёт", {
                state.confirm = AppState.Confirmation("Зафиксировать расчёт?", "Рекомендованные переводы сохранятся в истории. Фактические суммы можно будет уточнить позже.") {
                    state.change("Расчёт зафиксирован", Page.EVENT_CALCULATION) { fix(data.event.id) }
                }
            }, enabled = state.canWrite, accent = true)
        }} else null
    ) {
        Section("Кому и сколько перевести")
        if (calculation.transfers.isEmpty()) Empty(if (calculation.rounds.any { it.transfers.isNotEmpty() }) "Новых переводов к плану нет" else "Переводы не нужны")
        calculation.transfers.forEach { TransferRow(it, data) }
        Section("Балансы участников")
        if (calculation.rounds.any { it.transfers.isNotEmpty() }) Muted("Баланс с учётом плана переводов")
        val sponsoredIds = data.sponsors.map { it.participantId }.toSet()
        val sponsorIds = data.sponsors.map { it.sponsorId }.toSet()
        val sharesByParticipant = data.expenses.flatMap { it.shares.entries }
            .groupingBy { it.key }.fold(0L) { total, share -> total + share.value }
        calculation.balances.filterNot { it.participantId in sponsoredIds }.forEach { balance ->
            Block {
                ValueRow(data.person(balance.participantId), money(calculation.net(balance.participantId), true), MaterialTheme.typography.titleMedium)
                ValueRow("Оплачено", money(balance.paidKopecks))
                ValueRow("Доли", money(balance.shareKopecks))
                if (balance.participantId in sponsorIds) {
                    ValueRow("Из них свои", money(sharesByParticipant[balance.participantId] ?: 0L), MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val sponsoredPeople = data.people.filter { it.id in sponsoredIds }
        if (sponsoredPeople.isNotEmpty()) {
            Section("Не платят расходы")
            Block {
                for (person in sponsoredPeople) {
                    ValueRow(person.name, money(sharesByParticipant[person.id] ?: 0L), MaterialTheme.typography.titleMedium)
                }
            }
        }
        val myDetails = calculation.details.filter { it.responsibleParticipantId == user.participantId }
        if (myDetails.isNotEmpty()) {
            Section("Расшифровка вашего баланса")
            myDetails.forEach { detail ->
                Block {
                    Text(data.expenses.firstOrNull { it.id == detail.expenseId }?.name ?: "Расход", style = MaterialTheme.typography.titleMedium)
                    ValueRow("Доля: ${data.person(detail.participantId)}", money(detail.shareKopecks))
                    ValueRow("Оплачено", money(detail.paidKopecks))
                }
            }
        }
        Section("История расчётов")
        if (calculation.rounds.isEmpty()) Empty("Зафиксированных расчётов пока нет.")
        for (round in calculation.rounds.asReversed()) {
            Block {
                Text("Раунд ${round.number}", style = MaterialTheme.typography.titleMedium)
                round.at.displayTime()?.let { Muted(it) }
            }
            for (transfer in round.transfers) {
                TransferRow(transfer, data, busy = state.busy) {
                    state.editTransfer = transfer
                    state.page = Page.CORRECTION
                }
            }
        }
    }
}

@Composable
private fun TransferRow(transfer: Transfer, data: EventData, busy: Boolean = false, edit: (() -> Unit)? = null) {
    SummaryRow(
        "${data.person(transfer.fromParticipantId)} → ${data.person(transfer.toParticipantId)}",
        transfer.correctedAmountKopecks?.let { "Изначально ${money(transfer.amountKopecks)} · Скорректировано" }
            .orEmpty(),
        money(transfer.correctedAmountKopecks ?: transfer.amountKopecks), busy = busy, onClick = edit
    )
}

private fun parseTimestamp(timestamp: String): Instant? = runCatching { Instant.parse(timestamp) }.getOrNull()

internal fun String.displayTime(zone: TimeZone = TimeZone.currentSystemDefault()): String? {
    val date = parseTimestamp(this)?.toLocalDateTime(zone) ?: return null
    fun twoDigits(value: Int) = value.toString().padStart(2, '0')
    return "${twoDigits(date.day)}.${twoDigits(date.month.ordinal + 1)}.${date.year.toString().padStart(4, '0')} ${twoDigits(date.minute)}:${twoDigits(date.hour)}"
}
