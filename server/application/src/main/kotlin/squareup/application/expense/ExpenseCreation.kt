package squareup.application.expense

import squareup.application.project.SplitSpecification
import squareup.domain.money.Money
import kotlin.uuid.Uuid

data class ExpenseCreation(
    val name: String,
    val amount: Money,
    val payerId: Uuid,
    val debtorIds: Set<Uuid>?,
    val split: SplitSpecification = SplitSpecification(),
    val activityId: Uuid? = null,
    val clientId: Uuid? = null,
)
