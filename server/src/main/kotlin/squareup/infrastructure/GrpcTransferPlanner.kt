package squareup.infrastructure

import com.google.common.util.concurrent.MoreExecutors
import io.grpc.Grpc
import io.grpc.InsecureChannelCredentials
import io.grpc.Status
import reactor.core.publisher.Mono
import reactor.util.retry.Retry
import squareup.application.exception.DependencyTimeoutFailure
import squareup.application.exception.DependencyUnavailableFailure
import squareup.application.exception.ValidationFailure
import squareup.application.project.TransferPlanner
import squareup.domain.event.Balance
import squareup.domain.event.Transfer
import squareup.settlement.v1.CalculateRequest
import squareup.settlement.v1.CalculateResponse
import squareup.settlement.v1.ParticipantBalance
import squareup.settlement.v1.SettlementServiceGrpc
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

class GrpcTransferPlanner(
    target: String,
    private val deadlineMillis: Long = 1000,
) : TransferPlanner,
    AutoCloseable {
    private val channel = Grpc.newChannelBuilder(target, InsecureChannelCredentials.create()).build()
    private val client = SettlementServiceGrpc.newFutureStub(channel)

    override fun plan(balances: List<Balance>): Mono<List<Transfer>> {
        val request = CalculateRequest.newBuilder().addAllBalances(
            balances.map { balance ->
                ParticipantBalance.newBuilder()
                    .setParticipantId(balance.participantId.toString())
                    .setPaidKopecks(balance.paidKopecks)
                    .setShareKopecks(balance.shareKopecks)
                    .build()
            },
        ).build()
        return Mono.create<CalculateResponse> { sink ->
            val call = client.withDeadlineAfter(deadlineMillis, TimeUnit.MILLISECONDS).calculate(request)
            sink.onCancel { call.cancel(true) }
            call.addListener({
                if (!call.isCancelled) {
                    try {
                        sink.success(call.get())
                    } catch (failure: ExecutionException) {
                        sink.error(failure.cause ?: failure)
                    }
                }
            }, MoreExecutors.directExecutor())
        }.retryWhen(
            Retry.fixedDelay(1, Duration.ofMillis(120))
                .filter { Status.fromThrowable(it).code in setOf(Status.Code.UNAVAILABLE, Status.Code.DEADLINE_EXCEEDED) }
                .onRetryExhaustedThrow { _, signal -> signal.failure() },
        ).onErrorMap { failure ->
            when (Status.fromThrowable(failure).code) {
                Status.Code.DEADLINE_EXCEEDED -> DependencyTimeoutFailure("Settlement service timed out.")
                Status.Code.INVALID_ARGUMENT -> ValidationFailure("Settlement service rejected the balances.")
                else -> DependencyUnavailableFailure("Settlement service is unavailable.")
            }
        }.map { response ->
            response.transfersList.map { transfer ->
                Transfer(Uuid.parse(transfer.fromParticipantId), Uuid.parse(transfer.toParticipantId), transfer.amountKopecks)
            }
        }
    }

    override fun close() {
        channel.shutdown()
        if (!channel.awaitTermination(4, TimeUnit.SECONDS)) channel.shutdownNow()
    }
}
