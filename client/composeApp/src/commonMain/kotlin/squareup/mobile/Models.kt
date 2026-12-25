package squareup.mobile

import kotlinx.serialization.Serializable

@Serializable
data class User(val id: String, val participantId: String, val firstName: String, val lastName: String, val email: String, val login: String, val role: String) {
    val name get() = "$firstName $lastName"
}

@Serializable
data class Event(
    val id: String,
    val name: String,
    val participantIds: Set<String>,
    val expenseIds: List<String>,
    val historicalParticipantNames: Map<String, String> = emptyMap(),
)

@Serializable
data class Person(val id: String, val firstName: String, val lastName: String, val registered: Boolean = false, val userId: String? = null, val organizer: Boolean = false) {
    val name get() = "$firstName $lastName"
}

@Serializable
enum class SplitMode(val label: String) {
    EQUAL("Поровну между выбранными"),
    WEIGHTED("По весам"),
    EXACT("Точные суммы")
}

@Serializable
data class Split(val mode: SplitMode = SplitMode.EQUAL, val values: Map<String, Long> = emptyMap())

@Serializable
data class Expense(val id: String, val eventId: String, val name: String, val amountKopecks: Long, val payerId: String, val authorId: String, val shares: Map<String, Long>, val version: Long = 0, val activityId: String? = null, val split: Split = Split())

@Serializable
data class ExpenseRequest(val name: String, val amountKopecks: Long, val payerId: String, val debtorIds: Set<String>, val split: Split, val activityId: String? = null, val clientId: String? = null)

@Serializable
data class ExpenseUpdate(val name: String, val amountKopecks: Long, val payerId: String, val debtorIds: Set<String>, val split: Split, val activityId: String?, val clearActivity: Boolean, val expectedVersion: Long)

@Serializable
data class Balance(val participantId: String, val paidKopecks: Long, val shareKopecks: Long, val debtKopecks: Long)

@Serializable
data class Transfer(val fromParticipantId: String, val toParticipantId: String, val amountKopecks: Long, val id: String = "", val correctedAmountKopecks: Long? = null)

@Serializable
data class Round(val number: Int, val at: String, val transfers: List<Transfer>)

@Serializable
data class BalanceDetail(val expenseId: String, val participantId: String, val responsibleParticipantId: String, val paidKopecks: Long, val shareKopecks: Long)

@Serializable
data class Calculation(val eventId: String, val balances: List<Balance>, val transfers: List<Transfer>, val rounds: List<Round> = emptyList(), val remainingBalances: List<Balance> = emptyList(), val details: List<BalanceDetail> = emptyList())

@Serializable
data class Activity(val id: String, val name: String, val participantIds: Set<String>)

@Serializable
data class Sponsorship(val participantId: String, val sponsorId: String)

@Serializable
data class FeedEntry(val id: String, val type: String, val authorId: String, val at: String, val referenceId: String? = null, val text: String? = null)

@Serializable
data class Revision(val version: Long, val editorId: String, val action: String, val at: String?, val expense: ExpenseSnapshot)

@Serializable
data class ExpenseSnapshot(val name: String, val amountKopecks: Long, val payerId: String, val shares: Map<String, Long>)

@Serializable
data class ApiError(val code: String, val message: String)

@Serializable
data class Document(val id: String, val name: String, val contentType: String, val sizeBytes: Int, val authorId: String, val audience: Set<String> = emptySet(), val activityId: String? = null, val expenseId: String? = null, val complete: Boolean = false)

@Serializable
data class UploadRequest(val clientId: String, val name: String, val contentType: String, val sizeBytes: Int, val audience: Set<String>, val activityId: String?, val expenseId: String?)

@Serializable
data class Upload(val document: Document, val receivedParts: List<Int>, val partSize: Int)

data class EventData(
    val event: Event,
    val people: List<Person>,
    val expenses: List<Expense>,
    val calculation: Calculation,
    val activities: List<Activity>,
    val sponsors: List<Sponsorship>,
    val chat: List<FeedEntry>,
    val documents: List<Document>
) {
    fun person(id: String) = people.firstOrNull { it.id == id }?.name
        ?: event.historicalParticipantNames[id]?.let { "Бывший участник ($it)" }
        ?: "Бывший участник"
}

const val MAX_MONEY = 4294967295L

fun parseMoney(input: String): Long? {
    val normalized = input.trim().replace(" ", "").replace(',', '.')
    if (!normalized.matches(Regex("[0-9]{1,8}(\\.[0-9]{1,2})?"))) return null
    val pieces = normalized.split('.')
    val rubles = pieces[0].toLongOrNull() ?: return null
    val fraction = pieces.getOrNull(1)?.padEnd(2, '0')?.toLongOrNull() ?: 0L
    return (rubles * 100 + fraction).takeIf { it <= MAX_MONEY }
}

fun moneyInput(value: Long) = "${value / 100}.${(value % 100).toString().padStart(2, '0')}"

fun money(value: Long, signed: Boolean = false): String {
    val absolute = if (value < 0) 0uL - value.toULong() else value.toULong()
    val rubles = (absolute / 100u).toString().reversed().chunked(3).joinToString(" ").reversed()
    val decimal = if (absolute % 100u == 0uL) "" else ",${(absolute % 100u).toString().padStart(2, '0')}"
    return (if (value < 0) "−" else if (signed && value > 0) "+" else "") + rubles + decimal + " ₽"
}

fun sharesError(mode: SplitMode, amount: Long?, selected: Set<String>, values: Map<String, String>): String? {
    if (selected.isEmpty()) return "Выберите хотя бы одного участника"
    if (mode == SplitMode.EQUAL) return null
    if (mode == SplitMode.WEIGHTED) {
        if (selected.any { values[it]?.toLongOrNull()?.let { n -> n in 1..1000000 } != true }) return "Введите целые веса от 1 до 1 000 000"
    } else {
        val amounts = selected.map { parseMoney(values[it].orEmpty()) ?: return "Введите корректные суммы" }
        if (amounts.sum() != amount) return "Сумма долей должна совпадать с расходом"
    }
    return null
}

internal data class EventBalance(val label: String, val amount: Long? = null, val signed: Boolean = false) {
    val amountText get() = amount?.let { money(it, signed) }
}

fun Calculation.net(participant: String) = remainingBalances.ifEmpty { balances }
    .firstOrNull { it.participantId == participant }?.debtKopecks ?: 0L

internal data class OverviewBalance(val receivable: Long, val payable: Long) {
    val net get() = receivable - payable
}

internal fun overviewBalance(events: List<Event>, calculations: Map<String, Calculation>, participant: String): OverviewBalance? {
    var receivable = 0L
    var payable = 0L
    for (event in events) {
        val amount = (calculations[event.id] ?: return null).net(participant)
        if (amount > 0) receivable += amount else payable -= amount
    }
    return OverviewBalance(receivable, payable)
}

internal fun Calculation.eventBalance(event: Event, participant: String): EventBalance {
    val involved = participant in event.participantIds || balances.any { it.participantId == participant } ||
        remainingBalances.any { it.participantId == participant }
    if (involved) {
        val amount = net(participant)
        val label = when {
            amount > 0 -> "Вам должны"
            amount < 0 -> "Вы должны"
            else -> "Ваш баланс"
        }
        return EventBalance(label, amount, signed = true)
    }
    return when {
        transfers.isNotEmpty() -> EventBalance("К переводу", transfers.sumOf { it.amountKopecks })
        rounds.any { it.transfers.isNotEmpty() } -> EventBalance("Переводы в плане")
        event.expenseIds.isEmpty() -> EventBalance("Расходов пока нет")
        else -> EventBalance("Переводы не нужны")
    }
}

fun equalSharePreview(amount: Long, count: Int): String {
    val lower = amount / count
    return if (amount % count == 0L) money(lower) else "${money(lower)} – ${money(lower + 1)}"
}
