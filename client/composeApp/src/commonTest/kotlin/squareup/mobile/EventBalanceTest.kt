package squareup.mobile

import kotlin.test.Test
import kotlin.test.assertEquals

class EventBalanceTest {
    private val event = Event("event", "Поездка", setOf("payer", "guest"), listOf("expense"))
    private val transfer = Transfer("guest", "payer", 560000)
    private val calculation = Calculation("event", emptyList(), listOf(transfer))

    @Test
    fun adminOutsideEventSeesOutstandingTransfersInsteadOfPersonalZero() {
        assertEquals(EventBalance("К переводу", 560000), calculation.eventBalance(event, "admin"))
    }

    @Test
    fun savedPlanDoesNotImplyThatTransfersWerePaid() {
        val fixed = calculation.copy(transfers = emptyList(), rounds = listOf(Round(1, "", listOf(transfer))))
        assertEquals(EventBalance("Переводы в плане"), fixed.eventBalance(event, "admin"))
        assertEquals(EventBalance("Ваш баланс", 0, signed = true), fixed.eventBalance(event, "payer"))
    }
}
