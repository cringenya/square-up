package squareup.mobile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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

    @Test
    fun summaryUsesTheSamePersonalAmountAsEachEventAndExcludesGroupTransfers() {
        val second = event.copy(id = "second")
        val third = event.copy(id = "third", participantIds = setOf("other"))
        val gross = Balance("payer", 560000, 0, 560000)
        val firstCalculation = calculation.copy(balances = listOf(gross), remainingBalances = listOf(gross.copy(debtKopecks = 350000)))
        val secondCalculation = calculation.copy(eventId = second.id, balances = listOf(gross.copy(debtKopecks = -150000)))
        val results = mapOf(event.id to firstCalculation, second.id to secondCalculation, third.id to calculation.copy(eventId = third.id))
        val overview = overviewBalance(listOf(event, second, third), results, "payer")
        assertEquals(firstCalculation.eventBalance(event, "payer").amount, overview?.receivable)
        assertEquals(150000L, overview?.payable)
        assertEquals(200000L, overview?.net)
        assertNull(overviewBalance(listOf(event, second), mapOf(event.id to firstCalculation), "payer"))
    }

    @Test
    fun explicitZeroAfterApplyingPlanDoesNotFallBackToOriginalBalance() {
        val original = Balance("payer", 560000, 0, 560000)
        val fixed = calculation.copy(balances = listOf(original), remainingBalances = listOf(original.copy(debtKopecks = 0)))
        assertEquals(0L, fixed.net("payer"))
    }
}
