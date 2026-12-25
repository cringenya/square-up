package squareup.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid

@Composable
internal fun EventForm(state: AppState) {
    var name by remember { mutableStateOf(if (state.editEvent) state.current?.event?.name.orEmpty() else "") }
    var attempted by remember { mutableStateOf(false) }
    val error = required(name, "Введите название события")
    Screen(
        title = if (state.editEvent) "Редактирование события" else "Новое событие",
        actions = {
            Action(if (state.editEvent) "Сохранить название" else "Создать событие", {
                attempted = true
                if (error == null) state.saveEvent(name.trim())
            }, enabled = state.canWrite, accent = true)
        }
    ) {
        Field("Название", name, { name = it }, placeholder = "Поездка, ужин или встреча", error = error.takeIf { attempted }, enabled = !state.busy)
    }
}

private data class Option(val id: String?, val label: String)

@Composable
internal fun ExpenseForm(state: AppState, data: EventData, user: User) {
    val original = state.editExpense
    var amountText by remember { mutableStateOf(original?.let { moneyInput(it.amountKopecks) }.orEmpty()) }
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var payer by remember { mutableStateOf(original?.payerId ?: user.participantId.takeIf { id -> id in data.event.participantIds } ?: data.people.firstOrNull()?.id) }
    var activityId by remember { mutableStateOf(original?.activityId) }
    var mode by remember { mutableStateOf(original?.split?.mode ?: SplitMode.EQUAL) }
    var selected by remember { mutableStateOf(original?.shares?.keys ?: data.event.participantIds) }
    var weights by remember { mutableStateOf(original?.split?.takeIf { it.mode == SplitMode.WEIGHTED }?.values.orEmpty().mapValues { it.value.toString() }) }
    var amounts by remember { mutableStateOf(original?.shares.orEmpty().mapValues { moneyInput(it.value) }) }
    var attempted by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf(original?.version) }
    var submitted by remember { mutableStateOf<ExpenseRequest?>(null) }

    val enabled = !state.busy
    val current = original?.let { edit -> data.expenses.firstOrNull { it.id == edit.id } }
    val changed = original != null && current?.version != version
    val amount = parseMoney(amountText)?.takeIf { it > 0 }
    val amountError = "Введите сумму больше нуля с точностью до копейки".takeIf { amount == null }
    val nameError = required(name, "Введите название расхода")
    val options = listOf(Option(null, "Всё событие")) + data.activities.map { Option(it.id, it.name) }
    val activity = data.activities.firstOrNull { it.id == activityId }
    val allowed = if (activityId == null) data.event.participantIds else activity?.participantIds.orEmpty().intersect(data.event.participantIds)
    val debtors = data.people.filter { it.id in allowed }.map { Option(it.id, it.name) }.toMutableList()
    if (activityId == original?.activityId) {
        original?.shares?.keys.orEmpty().filterNot { it in allowed }.forEach { debtors += Option(it, data.person(it)) }
    }
    val payers = data.people.map { Option(it.id, it.name) }.toMutableList()
    original?.payerId?.takeIf { id -> payers.none { it.id == id } }?.let { payers += Option(it, data.person(it)) }
    val payerError = "Выберите плательщика".takeIf { payers.none { it.id == payer } }
    val values = when (mode) {
        SplitMode.WEIGHTED -> selected.associateWith { weights[it] ?: "1" }
        SplitMode.EXACT -> amounts
        SplitMode.EQUAL -> emptyMap()
    }
    val splitError = sharesError(mode, amount, selected, values)
        ?: "Обновите список участников и выберите доли заново".takeIf { selected.any { id -> debtors.none { it.id == id } } }
    val activityError = "Выберите доступное подсобытие".takeIf { activityId != null && activity == null }

    Screen(
        title = if (original == null) "Новый расход" else "Редактирование расхода",
        actions = {
            Action("Сохранить расход", {
                attempted = true
                if (amount != null && nameError == null && payerError == null && splitError == null && activityError == null) {
                    val splitValues = when (mode) {
                        SplitMode.EQUAL -> emptyMap()
                        SplitMode.WEIGHTED -> values.mapValues { it.value.toLong() }
                        SplitMode.EXACT -> selected.associateWith { checkNotNull(parseMoney(values.getValue(it))) }
                    }
                    val split = Split(mode, splitValues)
                    val actualPayer = checkNotNull(payer)
                    if (original == null) {
                        val draft = ExpenseRequest(name.trim(), amount, actualPayer, selected, split, activityId)
                        val previous = submitted
                        val request = if (previous?.copy(clientId = null) == draft) previous else draft.copy(clientId = Uuid.random().toString())
                        submitted = request
                        state.change("Расход сохранён") { createExpense(data.event.id, checkNotNull(request)) }
                    } else {
                        val request = ExpenseUpdate(name.trim(), amount, actualPayer, selected, split, activityId, activityId == null, checkNotNull(version))
                        state.change("Расход обновлён", Page.EXPENSE_DETAIL) { editExpense(original.id, request) }
                    }
                }
            }, enabled = state.canWrite && !changed, icon = Glyph.ARROW, accent = true)
        }
    ) {
        if (changed) {
            Block {
                if (current == null) Text("Расход удалён. Можно вернуться к событию.")
                else {
                    Text("На сервере появилась версия ${current.version}. Ваш черновик сохранён.")
                    Muted("${current.name} · ${money(current.amountKopecks)} · ${data.person(current.payerId)}")
                    Muted("Разделение: ${current.split.mode.label}")
                    current.shares.forEach { (id, value) -> Muted("${data.person(id)}: ${money(value)}") }
                    Action("Оставить мой вариант для сохранения", { version = current.version }, enabled = enabled, primary = false)
                }
            }
        }
        Field("Сумма, ₽", amountText, { amountText = it }, "0,00", error = amountError.takeIf { attempted }, keyboard = KeyboardType.Decimal, enabled = enabled, large = true)
        Field("Название", name, { name = it }, "Например, завтрак", error = nameError.takeIf { attempted }, enabled = enabled)
        Choice("Кто оплатил", payers.firstOrNull { it.id == payer }, payers, Option::label, { payer = it.id }, enabled, payerError.takeIf { attempted })
        if (data.activities.isNotEmpty() || activityId != null) {
            Choice("Подсобытие", options.firstOrNull { it.id == activityId }, options, Option::label, {
                activityId = it.id
                selected = (data.activities.firstOrNull { a -> a.id == it.id }?.participantIds ?: data.event.participantIds).intersect(data.event.participantIds)
            }, enabled, activityError.takeIf { attempted })
        }
        Choice("Способ разделения", mode, SplitMode.entries, SplitMode::label, { mode = it }, enabled)
        Spacer(Modifier.height(3.dp))
        Text("Участники", style = MaterialTheme.typography.titleSmall)
        for (debtor in debtors) {
            val id = debtor.id ?: continue
            val checked = id in selected
            CheckRow(debtor.label, checked, { selected = if (it) selected + id else selected - id }, enabled)
            if (checked && mode == SplitMode.WEIGHTED) {
                val value = weights[id] ?: "1"
                val error = "Введите целый вес от 1 до 1 000 000".takeIf { value.toLongOrNull()?.let { it in 1L..1_000_000L } != true }
                Field(
                    "Вес · ${debtor.label}", value, { weights = weights + (id to it) },
                    error = error.takeIf { attempted }, keyboard = KeyboardType.Number,
                    enabled = enabled, hint = "1 = одна доля, 2 = две доли"
                )
            }
            if (checked && mode == SplitMode.EXACT) {
                val value = amounts[id].orEmpty()
                Field("Доля, ₽ · ${debtor.label}", value, { amounts = amounts + (id to it) }, error = "Введите корректную долю".takeIf { attempted && parseMoney(value) == null }, keyboard = KeyboardType.Decimal, enabled = enabled)
            }
        }
        if (attempted && splitError != null) FormError(splitError)
        if (mode == SplitMode.EQUAL && amount != null && selected.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("На человека")
                Text(equalSharePreview(amount, selected.size), style = MaterialTheme.typography.titleMedium)
            }
        }
        if (mode == SplitMode.EXACT && selected.isNotEmpty()) {
            Muted("Вы указали ${money(selected.sumOf { parseMoney(amounts[it].orEmpty()) ?: 0L })} из ${money(amount ?: 0L)}")
        }
    }
}

@Composable
internal fun ParticipantForm(state: AppState, data: EventData) {
    val edit = state.editPerson
    var first by remember { mutableStateOf(edit?.firstName.orEmpty()) }
    var last by remember { mutableStateOf(edit?.lastName.orEmpty()) }
    var id by remember { mutableStateOf("") }
    var guest by remember { mutableStateOf(true) }
    var attempted by remember { mutableStateOf(false) }
    val firstError = required(first, "Введите имя")
    val lastError = required(last, "Введите фамилию")
    val idError = uuidError(id) ?: "Участник уже в событии".takeIf { id.trim().lowercase() in data.event.participantIds }
    Screen(
        title = if (edit == null) "Новый участник" else "Изменить имя участника",
        actions = {
            Action(if (edit == null) "Добавить участника" else "Сохранить имя", {
                attempted = true
                if (edit != null && firstError == null && lastError == null) {
                    state.change("Имя участника обновлено") { renameParticipant(edit.id, first.trim(), last.trim()) }
                } else if (edit == null && guest && firstError == null && lastError == null) {
                    state.change("Гость добавлен") { guest(data.event.id, first.trim(), last.trim()) }
                } else if (edit == null && !guest && idError == null) {
                    state.change("Участник добавлен") { addParticipant(data.event.id, id.trim()) }
                }
            }, enabled = state.canWrite, accent = true)
        }
    ) {
        if (edit == null) Choice("Кого добавить", guest, listOf(true, false), { if (it) "Гостя" else "Пользователя по ID" }, { guest = it; attempted = false }, !state.busy)
        if (guest || edit != null) {
            Field("Имя", first, { first = it }, error = firstError.takeIf { attempted }, enabled = !state.busy)
            Field("Фамилия", last, { last = it }, error = lastError.takeIf { attempted }, enabled = !state.busy)
        } else {
            Field("ID участника", id, { id = it }, placeholder = "Из профиля участника", error = idError.takeIf { attempted }, keyboard = KeyboardType.Ascii, enabled = !state.busy)
        }
    }
}

@Composable
internal fun ActivityForm(state: AppState, data: EventData) {
    val original = state.editActivity
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var selected by remember { mutableStateOf(original?.participantIds?.intersect(data.event.participantIds) ?: data.event.participantIds) }
    var attempted by remember { mutableStateOf(false) }
    val nameError = required(name, "Введите название подсобытия") ?: "Максимум 200 символов".takeIf { name.trim().length > 200 }
    Screen(
        title = if (original == null) "Новое подсобытие" else "Редактирование подсобытия",
        actions = {
            Action("Сохранить подсобытие", {
                attempted = true
                if (nameError == null && selected.isNotEmpty()) state.change("Подсобытие сохранено") {
                    activity(data.event.id, name.trim(), selected, original?.id)
                }
            }, enabled = state.canWrite, accent = true)
        }
    ) {
        Field("Название", name, { name = it }, error = nameError.takeIf { attempted }, enabled = !state.busy)
        Text("Участники", style = MaterialTheme.typography.titleSmall)
        for (person in data.people) {
            CheckRow(person.name, person.id in selected, { selected = if (it) selected + person.id else selected - person.id }, !state.busy)
        }
        if (attempted && selected.isEmpty()) FormError("Выберите хотя бы одного участника")
    }
}

@Composable
internal fun SponsorForm(state: AppState, data: EventData) {
    var participant by remember { mutableStateOf<Person?>(null) }
    var sponsor by remember { mutableStateOf<Option?>(null) }
    var attempted by remember { mutableStateOf(false) }
    val options = listOf(Option(null, "Участник платит за себя")) + data.people.filter { it.id != participant?.id }.map { Option(it.id, it.name) }
    Screen(
        title = "Спонсорство",
        actions = {
            Action("Сохранить спонсорство", {
                attempted = true
                val member = participant
                val choice = sponsor
                if (member != null && choice != null) {
                    state.confirm = AppState.Confirmation("Изменить спонсорство?", "Спонсор возьмёт на себя долю участника в расчёте по этому событию.") {
                        state.change("Спонсорство обновлено") { sponsor(data.event.id, member.id, choice.id) }
                    }
                }
            }, enabled = state.canWrite, accent = true)
        }
    ) {
        Choice("За кого платят", participant, data.people, Person::name, {
            participant = it
            val current = data.sponsors.firstOrNull { link -> link.participantId == it.id }?.sponsorId
            sponsor = Option(current, current?.let(data::person) ?: "Участник платит за себя")
        }, !state.busy, "Выберите участника".takeIf { attempted && participant == null })
        Choice("Кто платит", sponsor, options, Option::label, { sponsor = it }, !state.busy && participant != null)
    }
}

@Composable
internal fun CorrectionForm(state: AppState, data: EventData) {
    val transfer = state.editTransfer ?: return
    var input by remember { mutableStateOf(moneyInput(transfer.correctedAmountKopecks ?: transfer.amountKopecks)) }
    var attempted by remember { mutableStateOf(false) }
    val amount = parseMoney(input)
    Screen(
        title = "Корректировка перевода",
        actions = {
            Action("Сохранить сумму", {
                attempted = true
                if (amount != null) state.confirm = AppState.Confirmation("Изменить сумму перевода?", "Сумма ${money(amount)} будет учтена в следующих расчётах.") {
                    state.change("Сумма перевода обновлена", Page.EVENT_CALCULATION) { correct(data.event.id, transfer.id, amount) }
                }
            }, enabled = state.canWrite, accent = true)
        }
    ) {
        Muted("${data.person(transfer.fromParticipantId)} → ${data.person(transfer.toParticipantId)}")
        ValueRow("Плановая сумма", money(transfer.amountKopecks))
        Field("Фактическая сумма, ₽", input, { input = it }, placeholder = "0, если перевода не было", error = "Введите корректную сумму".takeIf { attempted && amount == null }, keyboard = KeyboardType.Decimal, enabled = !state.busy)
    }
}
