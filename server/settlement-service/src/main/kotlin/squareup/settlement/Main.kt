package squareup.settlement

import io.grpc.Grpc
import io.grpc.InsecureServerCredentials
import io.grpc.Status
import io.grpc.stub.StreamObserver
import squareup.domain.event.Balance
import squareup.domain.event.SettlementCalculator
import squareup.settlement.v1.CalculateRequest
import squareup.settlement.v1.CalculateResponse
import squareup.settlement.v1.PlannedTransfer
import squareup.settlement.v1.SettlementServiceGrpc
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

fun main() {
    val port = (System.getenv("SETTLEMENT_PORT") ?: "9090").toInt()
    require(port in 1..65535)
    val server = Grpc.newServerBuilderForPort(port, InsecureServerCredentials.create())
        .addService(SettlementRpc())
        .build()
        .start()
    Runtime.getRuntime().addShutdownHook(
        Thread({
            server.shutdown()
            if (!server.awaitTermination(6, TimeUnit.SECONDS)) server.shutdownNow()
        }, "settlement-shutdown"),
    )
    server.awaitTermination()
}

class SettlementRpc(private val calculator: SettlementCalculator = SettlementCalculator()) : SettlementServiceGrpc.SettlementServiceImplBase() {
    override fun calculate(request: CalculateRequest, response: StreamObserver<CalculateResponse>) {
        val transfers = try {
            val balances = request.balancesList.map { balance ->
                Balance(Uuid.parse(balance.participantId), balance.paidKopecks, balance.shareKopecks)
            }
            calculator.calculateTransfers(balances)
        } catch (_: IllegalArgumentException) {
            response.onError(Status.INVALID_ARGUMENT.withDescription("Invalid settlement balances.").asRuntimeException())
            return
        } catch (_: ArithmeticException) {
            response.onError(Status.INVALID_ARGUMENT.withDescription("Settlement amount exceeds the supported range.").asRuntimeException())
            return
        }
        response.onNext(
            CalculateResponse.newBuilder().addAllTransfers(
                transfers.map { transfer ->
                    PlannedTransfer.newBuilder()
                        .setFromParticipantId(transfer.fromParticipantId.toString())
                        .setToParticipantId(transfer.toParticipantId.toString())
                        .setAmountKopecks(transfer.amountKopecks)
                        .build()
                },
            ).build(),
        )
        response.onCompleted()
    }
}
