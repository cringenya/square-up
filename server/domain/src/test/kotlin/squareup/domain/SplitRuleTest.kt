package squareup.domain

import squareup.domain.expense.SplitRule
import squareup.domain.money.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.uuid.Uuid

class SplitRuleTest {
    private val first = Uuid.random()
    private val second = Uuid.random()
    private val third = Uuid.random()
    private val participants = setOf(first, second, third)

    @Test
    fun `equal split keeps all kopecks`() {
        val shares = SplitRule.Equal.split(Money(100u), participants)
        assertEquals(listOf(33u, 33u, 34u), shares.values.map { it.kopeck }.sorted())
    }

    @Test
    fun `weighted split allocates remaining kopecks to largest fractional shares`() {
        val weighted = SplitRule.Weighted(mapOf(first to 1, second to 3, third to 6))
        assertEquals(
            mapOf(first to Money(10u), second to Money(31u), third to Money(62u)),
            weighted.split(Money(103u), participants),
        )
        val large = SplitRule.Weighted(mapOf(first to Long.MAX_VALUE, second to Long.MAX_VALUE))
        assertEquals(
            listOf(2147483647u, 2147483648u),
            large.split(Money(UInt.MAX_VALUE), setOf(first, second)).values.map { it.kopeck }.sorted(),
        )
    }

    @Test
    fun `exact split requires the requested participants and amount`() {
        val shares = mapOf(first to Money(0u), second to Money(30u), third to Money(70u))
        assertEquals(shares, SplitRule.Exact(shares).split(Money(100u), participants))
        assertFailsWith<IllegalArgumentException> { SplitRule.Exact(shares).split(Money(99u), participants) }
        assertFailsWith<IllegalArgumentException> { SplitRule.Exact(shares).split(Money(100u), setOf(first, second)) }
        assertFailsWith<IllegalArgumentException> {
            SplitRule.Weighted(mapOf(first to 0, second to 3, third to 6)).split(Money(100u), participants)
        }
    }
}
