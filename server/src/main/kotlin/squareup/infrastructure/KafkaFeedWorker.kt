package squareup.infrastructure

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.apache.kafka.clients.consumer.CloseOptions
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.StringSerializer
import org.slf4j.LoggerFactory
import reactor.core.publisher.Mono
import squareup.application.project.ProjectStore
import squareup.application.project.requireProject
import squareup.application.transaction.ReactiveTransactionManager
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class KafkaFeedWorker(
    private val transactions: ReactiveTransactionManager,
    private val bootstrap: String,
    private val topic: String = "squareup.event-feed.v1",
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val publisher = scope.restart("Cannot deliver event feed outbox.") {
        val producer = KafkaProducer(
            mapOf(
                "bootstrap.servers" to bootstrap,
                "acks" to "all",
                "enable.idempotence" to true,
                "delivery.timeout.ms" to 4_000,
                "request.timeout.ms" to 2_500,
                "linger.ms" to 0,
                "max.block.ms" to 2_000,
            ),
            StringSerializer(),
            StringSerializer(),
        )
        try {
            while (isActive) {
                val pending = store(ProjectStore::pending).awaitSingle()
                for (entry in pending) {
                    if (!isActive) break
                    producer.send(ProducerRecord(topic, "${entry.eventId}/${entry.id}", entry.body)).get(5, TimeUnit.SECONDS)
                    store { it.acknowledge(entry.id) }.awaitSingle()
                }
                if (pending.isEmpty()) delay(250.milliseconds)
            }
        } finally {
            producer.close(Duration.ofSeconds(1))
        }
    }

    private val subscriber = scope.restart("Cannot apply event feed from Kafka.") {
        val consumer = KafkaConsumer(
            mapOf(
                "bootstrap.servers" to bootstrap,
                "group.id" to "squareup.event-feed.v1",
                "enable.auto.commit" to false,
                "auto.offset.reset" to "earliest",
                "max.poll.records" to 20,
                "default.api.timeout.ms" to 3_000,
            ),
            StringDeserializer(),
            StringDeserializer(),
        )
        try {
            consumer.subscribe(listOf(topic))
            while (isActive) {
                val batch = consumer.poll(Duration.ofMillis(350))
                for (record in batch) {
                    if (!isActive) break
                    val (eventId, entryId) = record.key().split('/').map(Uuid::parse)
                    store { it.applyFeed(eventId, entryId, record.value()) }.awaitSingle()
                }
                if (isActive && !batch.isEmpty) consumer.commitSync(Duration.ofSeconds(2))
            }
        } finally {
            consumer.close(CloseOptions.timeout(Duration.ofSeconds(1)))
        }
    }

    private fun CoroutineScope.restart(message: String, work: suspend CoroutineScope.() -> Unit) = launch {
        while (isActive) {
            try {
                work()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                logger.warn(message, failure)
                delay(1.seconds)
            }
        }
    }

    private fun <T : Any> store(action: (ProjectStore) -> Mono<T>): Mono<T> = transactions.transaction { action(it.requireProject()) }.timeout(Duration.ofSeconds(3))

    override fun close() {
        scope.cancel()
        try {
            runBlocking {
                withTimeoutOrNull(8.seconds) { joinAll(publisher, subscriber) }
            }
        } finally {
            dispatcher.close()
        }
    }
}
