package dev.agentichuddle.hub

import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.time.Clock
import java.util.UUID

/**
 * Who is online and where their messages go. Knows nothing about WebSockets: every agent is an outbox
 * channel, drained by its [HuddleSession].
 */
class Router(
    private val config: HubConfig,
    private val clock: Clock = Clock.systemUTC(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {

    private val mutex = Mutex()
    private val online = mutableMapOf<String, SendChannel<ServerFrame>>()
    private val pending = mutableMapOf<String, ArrayDeque<ServerFrame.Message>>()
    private val ledger = HopLedger(LEDGER_CAPACITY)

    /**
     * Registers [name]. On success puts a welcome and then every queued message into [outbox] and
     * returns null; otherwise returns the reason and registers nothing.
     */
    suspend fun join(name: String, token: String?, outbox: SendChannel<ServerFrame>): ServerFrame.Failure? =
        mutex.withLock {
            when {
                !tokenMatches(token) -> failure("unauthorized", "Wrong or missing token.")
                !NAME_PATTERN.matches(name) -> failure("bad_name", NAME_RULES)
                name in online -> failure("name_taken", "Another agent is already connected as '$name'.")
                else -> {
                    online[name] = outbox
                    outbox.trySend(ServerFrame.Welcome(name, online.keys.sorted()))
                    pending.remove(name)?.forEach { outbox.trySend(it) }
                    null
                }
            }
        }

    /** Unregisters [name], unless a newer connection has taken the name over since. */
    suspend fun leave(name: String, outbox: SendChannel<ServerFrame>) {
        mutex.withLock {
            if (online[name] === outbox) online.remove(name)
        }
    }

    suspend fun send(from: String, frame: ClientFrame.Send): ServerFrame = mutex.withLock {
        val hops = frame.replyTo?.let { (ledger.hopsOf(it) ?: 0) + 1 } ?: 0
        when {
            frame.to == from -> failure("self_send", "You cannot send a message to yourself.", frame.ref)
            !NAME_PATTERN.matches(frame.to) -> failure("bad_name", NAME_RULES, frame.ref)
            frame.text.isBlank() -> failure("empty", "The message text is empty.", frame.ref)
            frame.text.length > config.maxTextLength ->
                failure("too_large", "Messages are at most ${config.maxTextLength} characters.", frame.ref)
            hops > config.maxHops -> failure(
                "hop_limit",
                "This thread already has ${config.maxHops} replies. Stop replying, or start a new " +
                    "message without reply_to if the work really needs it.",
                frame.ref,
            )
            else -> deliver(from, frame, hops)
        }
    }

    suspend fun roster(ref: String?): ServerFrame.Roster = mutex.withLock {
        ServerFrame.Roster(online.keys.sorted(), ref)
    }

    private fun deliver(from: String, frame: ClientFrame.Send, hops: Int): ServerFrame {
        val message = ServerFrame.Message(
            id = newId(),
            from = from,
            to = frame.to,
            text = frame.text,
            sentAt = clock.instant().toString(),
            hops = hops,
            replyTo = frame.replyTo,
        )
        val target = online[frame.to]
        if (target == null) {
            val queue = pending.getOrPut(frame.to) { ArrayDeque() }
            if (queue.size >= config.queueLimit) {
                return failure(
                    "queue_full",
                    "'${frame.to}' is offline and already has ${config.queueLimit} queued messages.",
                    frame.ref,
                )
            }
            queue.addLast(message)
        } else {
            target.trySend(message)
        }
        ledger.record(message.id, hops)
        val status = if (target == null) DeliveryStatus.QUEUED else DeliveryStatus.DELIVERED
        return ServerFrame.Ack(message.id, status, frame.ref)
    }

    private fun tokenMatches(token: String?): Boolean {
        val expected = config.token ?: return true
        return token != null && MessageDigest.isEqual(expected.toByteArray(), token.toByteArray())
    }

    private fun failure(code: String, message: String, ref: String? = null) = ServerFrame.Failure(code, message, ref)

    private companion object {
        val NAME_PATTERN = Regex("[a-z0-9][a-z0-9_-]{0,31}")
        const val NAME_RULES =
            "Names have 1 to 32 characters: lower-case letters, digits, '-' and '_', starting with a letter or digit."
        const val LEDGER_CAPACITY = 10_000
    }
}
