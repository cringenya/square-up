package squareup.application.expense

import squareup.application.project.SplitSpecification
import squareup.domain.money.Money
import kotlin.uuid.Uuid

data class ExpenseUpdate(
    val name: String? = null,
    val amount: Money? = null,
    val payerId: Uuid? = null,
    val debtorIds: Set<Uuid>? = null,
    val split: SplitSpecification? = null,
    val activityId: Uuid? = null,
    val clearActivity: Boolean = false,
    val expectedVersion: Long? = null,
)
