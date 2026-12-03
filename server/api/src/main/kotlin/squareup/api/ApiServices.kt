package squareup.api

import squareup.application.account.AccountService
import squareup.application.event.EventService
import squareup.application.expense.ExpenseService
import squareup.application.participant.ParticipantService
import squareup.application.project.CollaborationService
import squareup.application.project.DocumentService
import squareup.application.project.SettlementWorkflow
import squareup.application.user.UserService

class ApiServices(
    val accounts: AccountService,
    val users: UserService,
    val participants: ParticipantService,
    val events: EventService,
    val expenses: ExpenseService,
    val settlements: SettlementWorkflow,
    val collaboration: CollaborationService,
    val documents: DocumentService,
)
