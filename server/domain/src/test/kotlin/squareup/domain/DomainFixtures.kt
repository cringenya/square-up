package squareup.domain

import squareup.domain.event.Event
import squareup.domain.expense.Expense
import squareup.domain.money.Money
import squareup.domain.user.Participant
import squareup.domain.user.User
import squareup.domain.user.UserRole
import kotlin.uuid.Uuid

fun contextOf(vararg participants: Participant): Map<Uuid, Participant> =
    participants.associateBy { it.getParticipantId() }

fun createUser(participant: Participant, role: UserRole = UserRole.USER): User = User.Builder()
    .withEmail("${participant.getParticipantId()}@example.test")
    .withLogin("user${participant.getParticipantId()}")
    .withPassword("test-password-hash")
    .withParticipant(participant)
    .withRole(role)
    .build()

fun registeredParticipant(firstName: String = "Anna"): Participant =
    createUser(Participant.build(firstName, "Ivanova")).getParticipant()

fun createEvent(vararg participants: Participant): Event = Event.Builder()
    .withName("Trip")
    .withParticipants(participants.toSet())
    .build()

fun createExpense(
    event: Event,
    payer: Participant,
    author: Participant,
    debtors: Set<Participant>,
    amount: Money = Money(100u)
): Expense = Expense.Builder()
    .withName("Dinner")
    .withAmount(amount)
    .withPayer(payer)
    .withAuthor(author)
    .withEvent(event)
    .withDebtors(debtors)
    .build()
