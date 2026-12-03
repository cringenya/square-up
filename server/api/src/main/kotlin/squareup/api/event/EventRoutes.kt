package squareup.api.event

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.coroutines.reactor.awaitSingle
import squareup.api.ApiServices
import squareup.api.expense.CreateExpenseRequest
import squareup.api.expense.toResponse
import squareup.api.http.parseId
import squareup.api.http.parseMoney
import squareup.api.http.pathId
import squareup.api.participant.CreateParticipantRequest
import squareup.api.participant.toResponse
import squareup.api.project.projectRoutes
import squareup.api.project.toResponse
import squareup.api.requireAccountSession
import squareup.application.expense.ExpenseCreation

fun Route.eventRoutes(services: ApiServices) {
    route("/events") {
        projectRoutes(services)
        get {
            val session = call.requireAccountSession()
            call.respond(services.events.findAll(session).awaitSingle().map { it.toResponse() })
        }
        post {
            val session = call.requireAccountSession()
            val request = call.receive<CreateEventRequest>()
            call.respond(HttpStatusCode.Created, services.events.create(session, request.name, request.participantIds.mapTo(mutableSetOf(), ::parseId)).awaitSingle().toResponse())
        }
        get("/{eventId}") {
            val session = call.requireAccountSession()
            val id = call.pathId("eventId")
            call.respond(services.events.findById(session, id).awaitSingle().toResponse())
        }
        patch("/{eventId}") {
            val session = call.requireAccountSession()
            val id = call.pathId("eventId")
            val request = call.receive<UpdateEventRequest>()
            call.respond(services.events.update(session, id, request.name).awaitSingle().toResponse())
        }
        delete("/{eventId}") {
            val session = call.requireAccountSession()
            val id = call.pathId("eventId")
            services.events.delete(session, id).awaitSingle()
            call.respond(HttpStatusCode.NoContent)
        }
        get("/{eventId}/participants") {
            val session = call.requireAccountSession()
            val id = call.pathId("eventId")
            call.respond(services.events.participants(session, id).awaitSingle().map { it.toResponse() })
        }
        post("/{eventId}/participants") {
            val session = call.requireAccountSession()
            val id = call.pathId("eventId")
            val request = call.receive<CreateParticipantRequest>()
            call.respond(HttpStatusCode.Created, services.events.createGuest(session, id, request.firstName, request.lastName).awaitSingle().toResponse())
        }
        put("/{eventId}/participants/{participantId}") {
            val session = call.requireAccountSession()
            val eventId = call.pathId("eventId")
            val participantId = call.pathId("participantId")
            call.respond(services.events.addParticipant(session, eventId, participantId).awaitSingle().toResponse())
        }
        delete("/{eventId}/participants/{participantId}") {
            val session = call.requireAccountSession()
            val eventId = call.pathId("eventId")
            val participantId = call.pathId("participantId")
            services.events.removeParticipant(session, eventId, participantId).awaitSingle()
            call.respond(HttpStatusCode.NoContent)
        }
        get("/{eventId}/expenses") {
            val session = call.requireAccountSession()
            val id = call.pathId("eventId")
            call.respond(services.expenses.findByEvent(session, id).awaitSingle().map { it.toResponse() })
        }
        post("/{eventId}/expenses") {
            val session = call.requireAccountSession()
            val id = call.pathId("eventId")
            val request = call.receive<CreateExpenseRequest>()
            val expense = services.expenses.create(
                session,
                id,
                ExpenseCreation(
                    request.name,
                    parseMoney(request.amountKopecks),
                    parseId(request.payerId),
                    request.debtorIds.takeIf { it.isNotEmpty() }?.map(::parseId)?.toSet(),
                    request.split,
                    request.activityId?.let(::parseId),
                    request.clientId?.let(::parseId),
                ),
            ).awaitSingle()
            call.respond(HttpStatusCode.Created, expense.toResponse())
        }
        get("/{eventId}/calculation") {
            val session = call.requireAccountSession()
            val id = call.pathId("eventId")
            call.respond(services.settlements.preview(session, id).awaitSingle().toResponse())
        }
    }
}
