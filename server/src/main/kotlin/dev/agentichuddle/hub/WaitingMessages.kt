package dev.agentichuddle.hub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.IOException
import java.time.Clock
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.toJavaDuration

/**
 * The messages that their recipients have not confirmed yet, per recipient and oldest first, mirrored in
 * [store]. A message older than [ttl] expires. Not thread-safe: [Router] guards it.
 */
class WaitingMessages(private val store: MessageStore, private val clock: Clock, private val ttl: Duration) {

    private val queues = mutableMapOf<String, ArrayDeque<ServerFrame.Message>>()

    /** Reads [store] once at startup, deletes the expired messages and returns the ones kept. */
    fun load(): List<ServerFrame.Message> {
        val cutoff = cutoff()
        val (expired, kept) = store.load().partition { sentAt(it) < cutoff }
        expired.forEach(::deleteFromStore)
        kept.forEach { queues.getOrPut(it.to) { ArrayDeque() }.addLast(it) }
        return kept
    }

    /** The messages waiting for [name], oldest first. */
    fun of(name: String): List<ServerFrame.Message> = queues[name].orEmpty().toList()

    /** Stores [message] and queues it for its recipient. Throws [IOException] if the store fails. */
    suspend fun add(message: ServerFrame.Message) {
        withContext(Dispatchers.IO) { store.save(message) }
        queues.getOrPut(message.to) { ArrayDeque() }.addLast(message)
    }

    suspend fun remove(message: ServerFrame.Message) {
        val queue = queues[message.to] ?: return
        queue.remove(message)
        if (queue.isEmpty()) queues.remove(message.to)
        withContext(Dispatchers.IO) { deleteFromStore(message) }
    }

    /** Removes every message older than [ttl]. Queues are in send order, so only their heads can expire. */
    suspend fun expire() {
        val cutoff = cutoff()
        queues.values.toList().forEach { queue ->
            while (queue.isNotEmpty() && sentAt(queue.first()) < cutoff) {
                val message = queue.first()
                log.info("Message {} for {} expired unread", message.id, message.to)
                remove(message)
            }
        }
    }

    private fun cutoff(): Instant = clock.instant().minus(ttl.toJavaDuration())

    private fun sentAt(message: ServerFrame.Message): Instant = Instant.parse(message.sentAt)

    /** A failed delete only means the message may come back, and be sent or expire again, after a restart. */
    private fun deleteFromStore(message: ServerFrame.Message) {
        try {
            store.delete(message)
        } catch (e: IOException) {
            log.warn("Could not delete stored message {}", message.id, e)
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(WaitingMessages::class.java)
    }
}
