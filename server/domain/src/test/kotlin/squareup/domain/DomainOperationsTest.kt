package squareup.domain

import squareup.domain.user.Participant
import squareup.domain.user.User
import squareup.domain.user.UserRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class DomainOperationsTest {
    @Test
    fun userUpdateChangesOwnProfileAndCredentialsWithoutChangingIdentityOrHistory() {
        val user = createUser(Participant.build("Anna", "Ivanova"))
        val participant = user.getParticipant()
        val event = createEvent(participant)
        val expense = createExpense(event, participant, participant, setOf(participant))
        val userId = user.getId()
        val originalLogin = user.getLogin()

        val updated = user.update("Maria", "Petrova", " NewLogin ", "new-password-hash")

        assertEquals("Maria", updated.getFirstName())
        assertEquals("Petrova", updated.getLastName())
        assertEquals("Anna", participant.getFirstName())
        assertEquals("Maria", updated.getParticipant().getFirstName())
        assertEquals("NewLogin", updated.getLogin())
        assertEquals("new-password-hash", updated.getPasswordHash())
        assertEquals(originalLogin, user.getLogin())
        assertEquals(userId, updated.getId())
        assertEquals(userId, participant.getUserId())
        assertEquals(participant.getParticipantId(), updated.getParticipantId())
        assertEquals(setOf(event.getId()), participant.getEventIds())
        assertEquals(setOf(expense.getId()), participant.getExpenseIds())
        assertEquals(UserRole.USER, updated.getRole())
    }

    @Test
    fun userDefaultArgumentsPreserveCurrentValues() {
        val participant = Participant.build("Anna", "Ivanova")
        val user = createUser(participant)
        val passwordHash = user.getPasswordHash()

        val updated = user.update(login = "ChangedLogin").update(firstName = "Maria").update()

        assertEquals("ChangedLogin", updated.getLogin())
        assertEquals("Maria", updated.getFirstName())
        assertEquals("Ivanova", updated.getLastName())
        assertEquals(passwordHash, updated.getPasswordHash())
    }

    @Test
    fun invalidUserUpdatesPreserveAllFields() {
        val participant = Participant.build("Anna", "Ivanova")
        val user = createUser(participant)
        val previous = userState(user)
        val operations = listOf<() -> Unit>(
            { user.update(firstName = "Maria", login = " ") },
            { user.update(firstName = "Maria", passwordHash = " ") },
            { user.update(firstName = " ", login = "Changed") },
            { user.update(firstName = "Maria", lastName = " ", login = "Changed") },
        )

        for (operation in operations) {
            assertFailsWith<IllegalArgumentException> { operation() }
            assertEquals(previous, userState(user))
        }
    }

    @Test
    fun userRoleIsExplicitlyCreatedRestoredAndChanged() {
        val user = createUser(Participant.build("Anna", "Ivanova"), UserRole.ADMIN)
        val participant = user.getParticipant()

        val restored = User.Builder().restore(
            user.getEmail(),
            user.getLogin(),
            user.getPasswordHash(),
            participant,
            user.getId(),
            UserRole.ADMIN,
        )

        assertEquals(UserRole.ADMIN, restored.getRole())
        assertEquals(user.getId(), restored.getId())
        assertEquals(user.getId(), participant.getUserId())
        val changed = restored.changeRole(UserRole.USER)
        assertEquals(UserRole.USER, changed.getRole())
        assertEquals(UserRole.ADMIN, restored.getRole())
        assertEquals(UserRole.ADMIN, user.getRole())
    }

    @Test
    fun restoringUserWithUnlinkedParticipantIsRejected() {
        val participant = Participant.build("Anna", "Ivanova")

        assertFailsWith<IllegalArgumentException> {
            User.Builder().restore("anna@example.test", "Anna", "hash", participant, Uuid.random(), UserRole.USER)
        }

        assertTrue(!participant.hasUserId())
    }

    @Test
    fun participantNameUpdateValidatesBothNamesBeforeChangingEither() {
        val participant = Participant.build("Anna", "Ivanova")

        assertFailsWith<IllegalArgumentException> { participant.updateName("Maria", " ") }

        assertEquals("Anna", participant.getFirstName())
        assertEquals("Ivanova", participant.getLastName())
        val updated = participant.updateName(lastName = "Petrova")
        assertEquals("Anna", participant.getFirstName())
        assertEquals("Ivanova", participant.getLastName())
        assertEquals("Petrova", updated.getLastName())
    }

    @Test
    fun eventUpdatePreservesMembershipExpensesAndIdentity() {
        val participant = createUser(Participant.build("Anna", "Ivanova")).getParticipant()
        val event = createEvent(participant)
        val expense = createExpense(event, participant, participant, setOf(participant))
        val eventId = event.getId()

        val updatedEvent = event.update(" New trip ")
        assertFailsWith<IllegalArgumentException> { event.update(" ") }

        assertEquals("New trip", updatedEvent.getName())
        assertEquals("Trip", event.getName())
        assertEquals(eventId, updatedEvent.getId())
        assertEquals(setOf(participant.getParticipantId()), updatedEvent.getParticipantIds())
        assertEquals(listOf(expense.getId()), updatedEvent.getExpenseIds())
    }

    @Test
    fun participantAndEventUpdatesKeepIndependentHistoryCollections() {
        val participant = createUser(Participant.build("Anna", "Ivanova")).getParticipant()
        val event = createEvent(participant)
        val expense = createExpense(event, participant, participant, setOf(participant))
        val updatedParticipant = participant.updateName(firstName = "Maria")
        val updatedEvent = event.update("Updated trip")

        event.removeExpense(expense, contextOf(participant))

        assertEquals(setOf(expense.getId()), updatedParticipant.getExpenseIds())
        assertTrue(participant.getExpenseIds().isEmpty())
        assertEquals(listOf(expense.getId()), updatedEvent.getExpenseIds())
        assertTrue(event.getExpenseIds().isEmpty())
    }

    @Test
    fun deletingExpenseClearsHistoryIncludingDepartedParticipants() {
        val author = createUser(Participant.build("Anna", "Ivanova")).getParticipant()
        val payer = Participant.build("Pavel", "Petrov")
        val debtor = Participant.build("Maria", "Petrova")
        val event = createEvent(author, payer, debtor)
        val expense = createExpense(event, payer, author, setOf(debtor))
        event.removeParticipant(debtor)

        event.removeExpense(expense, contextOf(author, payer, debtor))
        event.removeExpense(expense, emptyMap())

        assertTrue(event.getExpenseIds().isEmpty())
        assertTrue(author.getExpenseIds().isEmpty())
        assertTrue(payer.getExpenseIds().isEmpty())
        assertTrue(debtor.getExpenseIds().isEmpty())
        assertEquals(setOf(event.getId()), debtor.getEventIds())
    }

    @Test
    fun deletingOneExpensePreservesOtherExpensesAndHistory() {
        val author = createUser(Participant.build("Anna", "Ivanova")).getParticipant()
        val guest = Participant.build("Pavel", "Petrov")
        val event = createEvent(author, guest)
        val removed = createExpense(event, author, author, setOf(guest))
        val retained = createExpense(event, guest, author, setOf(author))

        event.removeExpense(removed, contextOf(author, guest))

        assertEquals(listOf(retained.getId()), event.getExpenseIds())
        assertEquals(setOf(retained.getId()), author.getExpenseIds())
        assertEquals(setOf(retained.getId()), guest.getExpenseIds())
    }

    @Test
    fun invalidDeletionContextPreservesExpenseAndAllHistory() {
        val author = createUser(Participant.build("Anna", "Ivanova")).getParticipant()
        val guest = Participant.build("Pavel", "Petrov")
        val outsider = Participant.build("Maria", "Petrova")
        val event = createEvent(author, guest)
        val expense = createExpense(event, author, author, setOf(guest))
        val contexts = listOf(
            contextOf(author),
            contextOf(author, guest, outsider),
            mapOf(author.getParticipantId() to author, guest.getParticipantId() to outsider),
        )

        for (context in contexts) {
            assertFailsWith<IllegalArgumentException> { event.removeExpense(expense, context) }
            assertEquals(listOf(expense.getId()), event.getExpenseIds())
            assertEquals(setOf(expense.getId()), author.getExpenseIds())
            assertEquals(setOf(expense.getId()), guest.getExpenseIds())
            assertTrue(outsider.getExpenseIds().isEmpty())
        }
    }

    @Test
    fun deletingExpenseThroughAnotherEventIsRejected() {
        val author = createUser(Participant.build("Anna", "Ivanova")).getParticipant()
        val event = createEvent(author)
        val anotherEvent = createEvent(author)
        val expense = createExpense(event, author, author, setOf(author))

        assertFailsWith<IllegalArgumentException> { anotherEvent.removeExpense(expense, contextOf(author)) }

        assertEquals(listOf(expense.getId()), event.getExpenseIds())
        assertTrue(anotherEvent.getExpenseIds().isEmpty())
        assertEquals(setOf(expense.getId()), author.getExpenseIds())
    }

    private fun userState(user: User): List<Any> = listOf(
        user.getId(),
        user.getParticipantId(),
        user.getFirstName(),
        user.getLastName(),
        user.getEmail(),
        user.getLogin(),
        user.getPasswordHash(),
        user.getRole(),
    )
}
