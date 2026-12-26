package squareup.mobile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MoneyTest {
    @Test
    fun parsesRussianAndDecimalAmountsWithoutRounding() {
        assertEquals(245050L, parseMoney("2 450,50"))
        assertEquals(240L, parseMoney("2.4"))
        assertEquals(1L, parseMoney("0,01"))
        assertEquals(0L, parseMoney("0"))
        assertEquals(MAX_MONEY, parseMoney("42949672,95"))
    }

    @Test
    fun rejectsInvalidAndOutOfRangeAmounts() {
        for (input in listOf("", "-5", "1.234", "0e1", "42949672,96", "100000000")) {
            assertNull(parseMoney(input), input)
        }
    }

    @Test
    fun formatsKopecksAndSignedBalances() {
        assertEquals("+2 450,50 ₽", money(245050, signed = true))
        assertEquals("−7,01 ₽", money(-701))
        assertEquals("0 ₽", money(0, signed = true))
        assertEquals("12,03 ₽", money(parseMoney(moneyInput(1203))!!))
    }

    @Test
    fun equalPreviewShowsBothPossibleSharesWhenRemainderExists() {
        assertEquals("800 ₽", equalSharePreview(240000, 3))
        assertEquals("33,33 ₽ – 33,34 ₽", equalSharePreview(10000, 3))
    }

    @Test
    fun validatesChosenParticipantsAndWeightValues() {
        assertNotNull(sharesError(SplitMode.EQUAL, 100, emptySet(), emptyMap()))
        assertNull(sharesError(SplitMode.WEIGHTED, 100, setOf("a", "b"), mapOf("a" to "1", "b" to "3")))
        assertNotNull(sharesError(SplitMode.WEIGHTED, 100, setOf("a"), mapOf("a" to "0")))
        assertNotNull(sharesError(SplitMode.WEIGHTED, 100, setOf("a"), emptyMap()))
    }

    @Test
    fun requiresExactSharesToAddUpToExpenseAmount() {
        val people = setOf("a", "b", "c")
        val amounts = mapOf("a" to "33,34", "b" to "66,66", "c" to "0")
        assertNull(sharesError(SplitMode.EXACT, 10000, people, amounts))
        assertNotNull(sharesError(SplitMode.EXACT, 10001, people, amounts))
        assertNotNull(sharesError(SplitMode.EXACT, 10000, people, amounts - "c"))
    }
}
