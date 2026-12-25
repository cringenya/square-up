package squareup.api.project

import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.serialization.Serializable
import squareup.api.ApiServices
import squareup.api.event.BalanceResponse
import squareup.api.event.CalculationResponse
import squareup.api.event.TransferResponse
import squareup.api.http.parseId
import squareup.api.http.pathId
import squareup.api.requireAccountSession
import squareup.application.exception.ValidationFailure
import squareup.application.project.Document
import squareup.application.project.DocumentService
import squareup.application.project.SettlementPreview

@Serializable
private data class ActivityRequest(val name: String, val participantIds: Set<String>)

@Serializable
private data class SponsorRequest(val sponsorId: String)

@Serializable
private data class TransferCorrectionRequest(val amountKopecks: Long)

@Serializable
private data class MessageRequest(val text: String, val clientId: String? = null)

@Serializable
private data class StartUploadRequest(
    val clientId: String,
    val name: String,
    val contentType: String,
    val sizeBytes: Int,
    val audience: Set<String> = emptySet(),
    val activityId: String? = null,
    val expenseId: String? = null,
)

@Serializable
private data class UploadPartRequest(val base64: String)

fun Route.projectRoutes(services: ApiServices) {
    val collaboration = services.collaboration
    val settlements = services.settlements
    route("/{eventId}") {
        get("/activities") {
            call.respond(collaboration.activities(call.requireAccountSession(), call.pathId("eventId")).awaitSingle())
        }
        post("/activities") {
            val request = call.receive<ActivityRequest>()
            val activity = collaboration.saveActivity(
                call.requireAccountSession(),
                call.pathId("eventId"),
                null,
                request.name,
                request.participantIds.map(::parseId).toSet(),
            ).awaitSingle()
            call.respond(HttpStatusCode.Created, activity)
        }
        put("/activities/{activityId}") {
            val request = call.receive<ActivityRequest>()
            call.respond(
                collaboration.saveActivity(
                    call.requireAccountSession(),
                    call.pathId("eventId"),
                    call.pathId("activityId"),
                    request.name,
                    request.participantIds.map(::parseId).toSet(),
                ).awaitSingle(),
            )
        }
        get("/sponsorships") {
            call.respond(collaboration.sponsorships(call.requireAccountSession(), call.pathId("eventId")).awaitSingle())
        }
        put("/sponsorships/{participantId}") {
            val request = call.receive<SponsorRequest>()
            collaboration.sponsor(call.requireAccountSession(), call.pathId("eventId"), call.pathId("participantId"), parseId(request.sponsorId)).awaitSingle()
            call.respond(HttpStatusCode.NoContent)
        }
        delete("/sponsorships/{participantId}") {
            collaboration.sponsor(call.requireAccountSession(), call.pathId("eventId"), call.pathId("participantId"), null).awaitSingle()
            call.respond(HttpStatusCode.NoContent)
        }
        get("/settlements") {
            call.respond(settlements.saved(call.requireAccountSession(), call.pathId("eventId")).awaitSingle())
        }
        post("/settlements") {
            call.respond(settlements.fix(call.requireAccountSession(), call.pathId("eventId")).awaitSingle())
        }
        patch("/settlements/transfers/{transferId}") {
            val request = call.receive<TransferCorrectionRequest>()
            call.respond(
                settlements.correct(
                    call.requireAccountSession(),
                    call.pathId("eventId"),
                    call.pathId("transferId"),
                    request.amountKopecks,
                ).awaitSingle(),
            )
        }
        get("/expenses/{expenseId}/history") {
            call.respond(services.expenses.history(call.requireAccountSession(), call.pathId("eventId"), call.pathId("expenseId")).awaitSingle())
        }
        get("/chat") {
            call.respond(collaboration.chat(call.requireAccountSession(), call.pathId("eventId")).awaitSingle())
        }
        post("/chat/messages") {
            val request = call.receive<MessageRequest>()
            val message = collaboration.message(
                call.requireAccountSession(),
                call.pathId("eventId"),
                request.text,
                request.clientId?.let(::parseId),
            ).awaitSingle()
            call.respond(HttpStatusCode.Created, message)
        }
        documentRoutes(services.documents)
    }
}

private fun Route.documentRoutes(documents: DocumentService) {
    route("/documents") {
        get {
            call.respond(documents.list(call.requireAccountSession(), call.pathId("eventId")).awaitSingle())
        }
        post {
            val request = call.receive<StartUploadRequest>()
            val draft = Document(
                request.clientId,
                request.name,
                request.contentType,
                request.sizeBytes,
                "",
                request.audience.map { parseId(it).toString() }.toSet(),
                request.activityId?.let { parseId(it).toString() },
                request.expenseId?.let { parseId(it).toString() },
            )
            call.respond(HttpStatusCode.Created, documents.start(call.requireAccountSession(), call.pathId("eventId"), draft).awaitSingle())
        }
        get("/{documentId}/upload") {
            call.respond(documents.status(call.requireAccountSession(), call.pathId("eventId"), call.pathId("documentId")).awaitSingle())
        }
        put("/{documentId}/parts/{index}") {
            val request = call.receive<UploadPartRequest>()
            val index = call.parameters["index"]?.toIntOrNull() ?: throw ValidationFailure("Invalid part index.")
            call.respond(documents.part(call.requireAccountSession(), call.pathId("eventId"), call.pathId("documentId"), index, request.base64).awaitSingle())
        }
        post("/{documentId}/complete") {
            call.respond(documents.complete(call.requireAccountSession(), call.pathId("eventId"), call.pathId("documentId")).awaitSingle())
        }
        delete("/{documentId}") {
            documents.delete(call.requireAccountSession(), call.pathId("eventId"), call.pathId("documentId")).awaitSingle()
            call.respond(HttpStatusCode.NoContent)
        }
        get("/{documentId}/content") {
            val content = documents.download(call.requireAccountSession(), call.pathId("eventId"), call.pathId("documentId")).awaitSingle()
            val disposition = ContentDisposition.Attachment.withParameter("filename*", content.document.name)
            call.response.header(HttpHeaders.ContentDisposition, disposition.toString())
            call.response.header(HttpHeaders.CacheControl, "private, no-store")
            call.response.header("X-Content-Type-Options", "nosniff")
            call.respondBytes(content.bytes, ContentType.Application.OctetStream)
        }
    }
}

fun SettlementPreview.toResponse(): CalculationResponse = CalculationResponse(
    eventId.toString(),
    balances.map { BalanceResponse(it.participantId.toString(), it.paidKopecks, it.shareKopecks, it.debtKopecks) },
    transfers.map { TransferResponse(it.fromParticipantId.toString(), it.toParticipantId.toString(), it.amountKopecks) },
    details,
    rounds,
    remainingBalances.map { BalanceResponse(it.participantId.toString(), it.paidKopecks, it.shareKopecks, it.debtKopecks) },
)
