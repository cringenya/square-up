package squareup.application.expense

import squareup.application.project.ExpenseRecord
import squareup.application.project.SplitSpecification
import squareup.domain.expense.Expense
import squareup.domain.money.Money
import kotlin.uuid.Uuid

data class ExpenseProfile(
    val id: Uuid,
    val eventId: Uuid,
    val name: String,
    val amount: Money,
    val payerId: Uuid,
    val authorId: Uuid,
    val shares: Map<Uuid, Money>,
    val version: Long = 0,
    val activityId: String? = null,
    val split: SplitSpecification = SplitSpecification(),
) {
    companion object {
        fun from(expense: Expense, record: ExpenseRecord? = null): ExpenseProfile = ExpenseProfile(
            expense.getId(), expense.getEventId(), expense.getName(), expense.getAmount(),
            expense.getPayerId(), expense.getAuthorId(), expense.getShares(),
            record?.latest?.version ?: 0, record?.latest?.expense?.activityId, record?.latest?.expense?.split ?: SplitSpecification(),
        )
    }
}
