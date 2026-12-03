package squareup.domain.expense

import squareup.domain.event.Event
import squareup.domain.money.Money
import squareup.domain.user.Participant
import kotlin.uuid.Uuid

class Expense private constructor(
    private val name: String,
    private val amount: Money,
    private val payerId: Uuid,
    private val debtorIds: Set<Uuid>,
    private val authorId: Uuid,
    private val event: Event,
    private val shares: Map<Uuid, Money>,
    hasRegisteredParticipant: Boolean,
    private val expenseId: Uuid = Uuid.random(),
    private val previous: Expense? = null,
) {

    init {
        require(name.isNotBlank()) { "Name of expense must not be blank." }
        require(hasRegisteredParticipant) { "At least one registered user must have access to the expense." }
    }

    class Builder {
        private var name: String = ""
        private var amount: Money? = null
        private var payer: Participant? = null
        private var debtors = mutableSetOf<Participant>()
        private var author: Participant? = null
        private var event: Event? = null
        private var rule: SplitRule = SplitRule.Equal

        fun withSplitRule(rule: SplitRule): Builder = apply { this.rule = rule }

        fun withName(name: String): Builder {
            require(name.isNotBlank()) { "Name of expense must not be blank." }
            this.name = name
            return this
        }

        fun withAmount(amount: Money): Builder {
            require(amount.kopeck > 0u) { "Amount of expense must be positive." }
            this.amount = amount
            return this
        }

        fun withPayer(payer: Participant): Builder {
            this.payer = payer
            return this
        }

        fun withDebtor(debtor: Participant): Builder {
            this.debtors.add(debtor)
            return this
        }

        fun withDebtors(debtors: Set<Participant>): Builder {
            require(debtors.isNotEmpty()) { "Debtors of expense must not be empty." }
            this.debtors = debtors.toMutableSet()
            return this
        }

        fun withAuthor(author: Participant): Builder {
            this.author = author
            return this
        }

        fun withEvent(event: Event): Builder {
            this.event = event
            return this
        }

        fun build(id: Uuid = Uuid.random()): Expense {
            require(name.isNotBlank()) { "Name of expense must be set and not blank before initializing." }
            require(debtors.isNotEmpty()) { "Debtors of expense must be set before initializing." }

            val expenseAmount = requireNotNull(amount) { "Amount of expense must be set before initializing." }
            require(expenseAmount.kopeck > 0u) { "Amount of expense mustn't be zero." }
            val expenseEvent = requireNotNull(event) { "Expense's event must not be null." }
            val expensePayer = requireNotNull(payer) { "Payer of expense must be set before initializing." }
            val expenseAuthor = requireNotNull(author) { "Author of expense must be set before initializing." }
            require(expenseEvent.hasParticipant(expenseAuthor) || expenseAuthor.hasUserId()) {
                "Author outside event must be registered."
            }
            val debtorIds = debtors.mapTo(mutableSetOf()) { it.getParticipantId() }
            val shares = rule.split(expenseAmount, debtorIds)
            val expense = Expense(
                name,
                expenseAmount,
                expensePayer.getParticipantId(),
                debtorIds,
                expenseAuthor.getParticipantId(),
                expenseEvent,
                shares,
                expensePayer.hasUserId() || expenseAuthor.hasUserId() || debtors.any { it.hasUserId() },
                id,
            )
            expenseEvent.addExpense(expense)
            expenseAuthor.addExpense(expense)
            return expense
        }

        fun restore(
            name: String,
            amount: Money,
            payer: Participant,
            debtors: Set<Participant>,
            author: Participant,
            event: Event,
            shares: Map<Uuid, Money>,
            id: Uuid,
        ): Expense {
            require(name.isNotBlank()) { "Cannot restore expense with blank name." }
            require(amount.kopeck > 0u) { "Cannot restore expense with zero amount." }
            require(debtors.isNotEmpty()) { "Cannot restore expense having empty debtors set." }
            val debtorIds = debtors.mapTo(mutableSetOf()) { it.getParticipantId() }
            require(shares.keys == debtorIds) { "Cannot restore shares with different debtors included." }
            require(shares.values.sumOf { it.kopeck.toULong() } == amount.kopeck.toULong()) { "Cannot restore expense with shares having different amount." }
            return Expense(
                name,
                amount,
                payer.getParticipantId(),
                debtorIds,
                author.getParticipantId(),
                event,
                shares.toMap(),
                payer.hasUserId() || author.hasUserId() || debtors.any { it.hasUserId() },
                id,
            )
        }
    }

    fun getEventId(): Uuid = event.getId()
    fun getId(): Uuid = expenseId
    fun getName() = name
    fun getAmount() = amount
    fun getPayerId(): Uuid = payerId
    fun getDebtorIds(): Set<Uuid> = debtorIds.toSet()
    fun getAuthorId(): Uuid = authorId
    fun getShares(): Map<Uuid, Money> = shares.toMap()

    fun getParticipantIds(): Set<Uuid> = buildSet {
        add(authorId)
        add(payerId)
        addAll(debtorIds)
    }

    fun hasParticipant(participantId: Uuid): Boolean = participantId == payerId || participantId == authorId || participantId in debtorIds

    fun update(
        name: String = this.name,
        amount: Money = this.amount,
        payerId: Uuid = this.payerId,
        debtorIds: Set<Uuid> = this.debtorIds,
        participants: Map<Uuid, Participant> = emptyMap(),
        splitRule: SplitRule? = null,
    ): Expense {
        validateFields(name, amount, debtorIds)

        val debtorsChanged = debtorIds != this.debtorIds
        val participantsChanged = payerId != this.payerId || debtorsChanged
        val updatedDebtorIds = if (debtorsChanged) {
            debtorIds.toSet()
        } else {
            this.debtorIds
        }

        val affectedParticipants = if (participantsChanged) {
            prepareParticipants(payerId, updatedDebtorIds, participants)
        } else {
            emptyMap()
        }

        val updatedShares = if (splitRule != null || amount != this.amount || debtorsChanged) {
            (splitRule ?: SplitRule.Equal).split(amount, updatedDebtorIds)
        } else {
            shares
        }
        val updated = Expense(
            name, amount, payerId, updatedDebtorIds.toSet(), authorId, event,
            updatedShares.toMap(), true, expenseId, this,
        )

        for (participant in affectedParticipants.values) {
            participant.updateExpenseHistory(updated)
        }
        return updated
    }

    private fun validateFields(name: String, amount: Money, debtorIds: Set<Uuid>) {
        require(name.isNotBlank()) { "Name of expense must not be blank." }
        require(amount.kopeck > 0u) { "Amount of expense must be positive." }
        require(debtorIds.isNotEmpty()) { "Debtors of expense must not be empty." }
    }

    private fun prepareParticipants(
        updatedPayerId: Uuid,
        updatedDebtorIds: Set<Uuid>,
        participants: Map<Uuid, Participant>,
    ): Map<Uuid, Participant> {
        val context = participants.toMap()
        val requiredIds = buildSet {
            add(authorId)
            add(payerId)
            addAll(debtorIds)
            add(updatedPayerId)
            addAll(updatedDebtorIds)
        }

        require(context.keys == requiredIds) {
            "Participants must match previous and updated expense participants."
        }
        require(context.all { (id, participant) -> id == participant.getParticipantId() }) {
            "Participant id must match its map key."
        }
        validateNewParticipants(updatedPayerId, updatedDebtorIds)
        validateRegisteredParticipant(context, updatedPayerId, updatedDebtorIds)
        return context
    }

    private fun validateNewParticipants(updatedPayerId: Uuid, updatedDebtorIds: Set<Uuid>) {
        require(updatedPayerId == payerId || event.hasParticipant(updatedPayerId)) {
            "Payer of expense must be in event."
        }
        require(updatedDebtorIds.all { it in debtorIds || event.hasParticipant(it) }) {
            "New debtors of expense must be in event."
        }
    }

    private fun validateRegisteredParticipant(
        participants: Map<Uuid, Participant>,
        updatedPayerId: Uuid,
        updatedDebtorIds: Set<Uuid>,
    ) {
        require(
            participants.getValue(authorId).hasUserId() ||
                participants.getValue(updatedPayerId).hasUserId() ||
                updatedDebtorIds.any { participants.getValue(it).hasUserId() },
        ) {
            "At least one registered user must have access to the expense."
        }
    }

    fun addDebtor(debtor: Participant): Expense {
        require(event.hasParticipant(debtor)) { "Debtor of expense must be in event." }
        val debtorId = debtor.getParticipantId()
        if (debtorId in debtorIds) return this

        val updatedDebtorIds = debtorIds + debtorId
        val updated = Expense(
            name, amount, payerId, updatedDebtorIds, authorId, event,
            SplitRule.Equal.split(amount, updatedDebtorIds), true, expenseId, this,
        )
        debtor.addExpense(updated)
        return updated
    }

    fun replaces(other: Expense): Boolean = this === other || previous?.replaces(other) == true
}
