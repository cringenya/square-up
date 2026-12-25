package squareup.application.event

import squareup.domain.event.Event
import kotlin.uuid.Uuid

data class EventProfile(
    val id: Uuid,
    val name: String,
    val participantIds: Set<Uuid>,
    val expenseIds: List<Uuid>,
    val historicalParticipantNames: Map<Uuid, String> = emptyMap(),
) {
    companion object {
        fun from(event: Event): EventProfile = EventProfile(event.getId(), event.getName(), event.getParticipantIds(), event.getExpenseIds())
    }
}
