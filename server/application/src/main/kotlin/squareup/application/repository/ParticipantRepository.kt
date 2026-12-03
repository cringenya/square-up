package squareup.application.repository

import squareup.domain.user.Participant
import kotlin.uuid.Uuid

interface ParticipantRepository {
    fun findById(id: Uuid): Participant?
    fun findAll(): List<Participant>
    fun save(participant: Participant)
    fun delete(id: Uuid): Boolean
}
