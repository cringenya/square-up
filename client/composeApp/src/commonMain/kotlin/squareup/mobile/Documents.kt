package squareup.mobile

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid

internal const val MAX_FILE_SIZE = 10_485_760
internal const val PICK_ERROR = "Не удалось прочитать файл. Выберите файл размером от 1 байта до 10 МБ."
internal const val SAVE_ERROR = "Не удалось сохранить файл. Выберите другую папку."

internal data class LocalDocument(val name: String, val mediaType: String, val bytes: ByteArray)

@Composable
internal expect fun rememberOpenDocument(receive: (LocalDocument) -> Unit, error: (String) -> Unit): () -> Unit

@Composable
internal expect fun rememberSaveDocument(result: (String?) -> Unit): (LocalDocument) -> Unit

@Composable
internal fun DocumentsScreen(state: AppState, data: EventData) {
    val save = rememberSaveDocument {
        if (it == null) state.notice = "Файл сохранён на устройстве" else state.error = it
    }
    Screen(title = "Документы", actions = {
        Action("Добавить документ", { state.page = Page.UPLOAD }, enabled = state.canWrite, icon = Glyph.PLUS, accent = true)
    }) {
        if (data.documents.isEmpty()) Empty("Документов пока нет")
        for (document in data.documents) {
            var menu by remember(document.id) { mutableStateOf(false) }
            val expense = data.expenses.firstOrNull { it.id == document.expenseId }
            val activity = data.activities.firstOrNull { it.id == document.activityId }
            Block {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(document.name, style = MaterialTheme.typography.titleMedium)
                        (expense?.name ?: activity?.name)?.let { Muted(it) }
                        if (document.audience.isNotEmpty()) Muted("Ограниченный доступ")
                    }
                    IconButtonFor(Glyph.DOWNLOAD, "Сохранить на устройство", {
                        state.download(document) { save(LocalDocument(document.name, document.contentType, it)) }
                    }, enabled = !state.busy)
                    if (document.authorId == state.user?.participantId) {
                        Box {
                            IconButtonFor(Glyph.MORE, "Действия для ${document.name}", { menu = true }, enabled = state.canWrite)
                            DropdownMenu(menu, { menu = false }, shape = Corner, containerColor = LocalPalette.current.surface) {
                                MenuItem("Удалить документ", state.canWrite) {
                                    menu = false
                                    state.confirm = AppState.Confirmation("Удалить документ?", "Файл «${document.name}» будет удалён из события.") {
                                        state.change("Документ удалён", Page.DOCUMENTS) { deleteDocument(data.event.id, document.id) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class Attachment(val label: String, val activityId: String? = null, val expenseId: String? = null)

@Composable
internal fun UploadScreen(state: AppState, data: EventData) {
    var file by remember { mutableStateOf<LocalDocument?>(null) }
    var name by remember { mutableStateOf("") }
    var request by remember { mutableStateOf<UploadRequest?>(null) }
    var limited by remember { mutableStateOf(false) }
    var audience by remember { mutableStateOf(setOf<String>()) }
    var attempted by remember { mutableStateOf(false) }
    var pickError by remember { mutableStateOf<String?>(null) }
    val event = Attachment("К событию")
    var attachment by remember { mutableStateOf(event) }
    val options = listOf(event) + data.activities.map { Attachment("Подсобытие · ${it.name}", activityId = it.id) } +
        data.expenses.map { Attachment("Расход · ${it.name}", expenseId = it.id) }
    val pick = rememberOpenDocument({
        file = it
        name = it.name
        request = null
        pickError = null
    }, { pickError = it })
    val nameError = when {
        name.isBlank() -> "Введите имя файла"
        name.length > 255 -> "Максимум 255 символов"
        name.any { it.isISOControl() || it == '/' || it == '\\' } || name in setOf(".", "..") -> "Используйте имя файла без разделителей пути"
        else -> null
    }
    val recipients = audience.intersect(data.event.participantIds)
    Screen(title = "Новый документ", actions = {
        Action(if (request == null) "Загрузить документ" else "Продолжить загрузку", {
            attempted = true
            val selected = file
            if (selected != null && nameError == null && attachment in options && (!limited || recipients.isNotEmpty())) {
                val draft = UploadRequest(
                    "", name.trim(), selected.mediaType, selected.bytes.size,
                    if (limited) recipients else emptySet(), attachment.activityId, attachment.expenseId
                )
                val previous = request
                val next = if (previous != null && previous.copy(clientId = "") == draft) previous else draft.copy(clientId = Uuid.random().toString())
                request = next
                state.upload(next, selected.bytes)
            }
        }, enabled = state.canWrite, accent = true)
    }) {
        Action(if (file == null) "Выбрать файл до 10 МБ" else "Заменить файл", pick, enabled = !state.busy, primary = false)
        pickError?.let { FormError(it) }
        if (attempted && file == null) FormError("Выберите файл")
        file?.let { Block { Text(it.name) } }
        Field("Имя файла", name, { name = it }, error = nameError.takeIf { attempted }, enabled = !state.busy)
        Choice("Прикрепить", attachment.takeIf { it in options }, options, Attachment::label, { attachment = it }, !state.busy)
        if (attempted && attachment !in options) FormError("Выберите доступный расход или подсобытие")
        Choice("Кому доступен", limited, listOf(false, true), { if (it) "Выбранным участникам" else "Всей группе" }, { limited = it }, !state.busy)
        if (limited) {
            data.people.forEach { person ->
                CheckRow(person.name, person.id in recipients, { audience = if (it) audience + person.id else audience - person.id }, !state.busy)
            }
            if (attempted && recipients.isEmpty()) FormError("Выберите хотя бы одного участника")
        }
    }
}
