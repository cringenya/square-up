package squareup.application.event

import squareup.domain.event.Balance
import squareup.domain.event.Transfer
import kotlin.uuid.Uuid

data class Settlement(val eventId: Uuid, val balances: List<Balance>, val transfers: List<Transfer>)
