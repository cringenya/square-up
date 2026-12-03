package squareup.domain.expense

import squareup.domain.money.Money
import java.math.BigInteger
import kotlin.uuid.Uuid

sealed interface SplitRule {
    data object Equal : SplitRule

    data class Weighted(val weights: Map<Uuid, Long>) : SplitRule

    data class Exact(val amounts: Map<Uuid, Money>) : SplitRule

    fun split(amount: Money, participants: Set<Uuid>): Map<Uuid, Money> {
        require(participants.isNotEmpty()) { "At least one debtor is required." }
        return when (this) {
            Equal -> participants.zip(amount.splitEvenly(participants.size)).toMap()
            is Exact -> {
                require(amounts.keys == participants) { "Exact amounts must cover all debtors." }
                require(amounts.values.sumOf { it.kopeck.toLong() } == amount.kopeck.toLong()) {
                    "Exact amounts must add up to the expense total."
                }
                amounts.toMap()
            }

            is Weighted -> {
                require(weights.keys == participants && weights.values.all { it > 0 }) {
                    "Every debtor must have a positive weight."
                }
                val totalWeight = weights.values.fold(BigInteger.ZERO) { total, weight -> total + weight.toBigInteger() }
                val shares = weights.map { (id, weight) ->
                    val (whole, remainder) = (amount.kopeck.toLong().toBigInteger() * weight.toBigInteger()).divideAndRemainder(totalWeight)
                    WeightedShare(id, whole.toLong(), remainder)
                }.shuffled().sortedByDescending { it.remainder }
                val extraKopecks = amount.kopeck.toLong() - shares.sumOf { it.whole }
                shares.mapIndexed { index, share ->
                    share.participantId to Money((share.whole + if (index < extraKopecks) 1 else 0).toUInt())
                }.toMap()
            }
        }
    }
}

private data class WeightedShare(val participantId: Uuid, val whole: Long, val remainder: BigInteger)
