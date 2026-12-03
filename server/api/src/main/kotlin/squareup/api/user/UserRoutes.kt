package squareup.api.user

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.reactor.awaitSingle
import squareup.api.http.parseId
import squareup.api.http.parseRole
import squareup.api.http.pathId
import squareup.api.requireAccountSession
import squareup.application.account.Registration
import squareup.application.user.UserService
import squareup.application.user.UserUpdate

fun Route.userRoutes(users: UserService) {
    route("/users") {
        get("/me") {
            val session = call.requireAccountSession()
            call.respond(users.current(session).awaitSingle().toResponse())
        }
        get {
            val session = call.requireAccountSession()
            call.respond(users.findAll(session).awaitSingle().map { it.toResponse() })
        }
        post {
            val session = call.requireAccountSession()
            val request = call.receive<CreateUserRequest>()
            val user = users.create(session, Registration(parseId(request.participantId), request.email, request.login, request.password), parseRole(request.role)).awaitSingle()
            call.respond(HttpStatusCode.Created, user.toResponse())
        }
        get("/{userId}") {
            val session = call.requireAccountSession()
            val id = call.pathId("userId")
            call.respond(users.findById(session, id).awaitSingle().toResponse())
        }
        patch("/{userId}") {
            val session = call.requireAccountSession()
            val id = call.pathId("userId")
            val request = call.receive<UpdateUserRequest>()
            call.respond(users.update(session, id, UserUpdate(request.firstName, request.lastName, request.login, request.password)).awaitSingle().toResponse())
        }
        patch("/{userId}/role") {
            val session = call.requireAccountSession()
            val id = call.pathId("userId")
            val request = call.receive<RoleRequest>()
            call.respond(users.changeRole(session, id, parseRole(request.role)).awaitSingle().toResponse())
        }
        delete("/{userId}") {
            val session = call.requireAccountSession()
            val id = call.pathId("userId")
            users.delete(session, id).awaitSingle()
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
