package dev.agentichuddle.hub

import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.util.UUID

/**
 * Who is online and where their messages go. Knows nothing about WebSockets: every agent is an outbox
 * channel, drained by its [HuddleSession].
 *
 * A message waits in the hub, and in [MessageStore], until its recipient confirms it with [ack]. A message to an
 * agent that joined without acks counts as confirmed once it is in that agent's outbox. A message that is
 * still waiting after [HubConfig.messageTtl] is dropped.
 */
class Router(
    private val config: HubConfig,
    private val clock: Clock = Clock.systemUTC(),
    store: MessageStore = MemoryOnlyStore,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {

    private class Connection(val outbox: SendChannel<ServerFrame>, val acks: Boolean)

    private val mutex = Mutex()
    private val online = mutableMapOf<String, Connection>()

    private val waiting = WaitingMessages(store, clock, config.messageTtl)
    private val ledger = HopLedger(LEDGER_CAPACITY)

    init {
        waiting.load().forEach { ledger.record(it.id, it.hops) }
    }

    /**
     * Registers [name]. On success puts a welcome and then every waiting message into [outbox] and
     * returns null; otherwise returns the reason and registers nothing. With [acks] the messages keep
     * waiting until the agent confirms them, and come again on its next join if it does not.
     */
    suspend fun join(
        name: String,
        token: String?,
        outbox: SendChannel<ServerFrame>,
        acks: Boolean = false,
    ): ServerFrame.Failure? = mutex.withLock {
        when {
            !tokenMatches(token) -> failure("unauthorized", "Wrong or missing token.")
            !NAME_PATTERN.matches(name) -> failure("bad_name", NAME_RULES)
            name in online -> failure("name_taken", "Another agent is already connected as '$name'.")
            else -> {
                waiting.expire()
                online[name] = Connection(outbox, acks)
                outbox.trySend(ServerFrame.Welcome(name, online.keys.sorted()))
                val messages = waiting.of(name)
                messages.forEach { outbox.trySend(it) }
                if (!acks) messages.forEach { waiting.remove(it) }
                null
            }
        }
    }

    /** Unregisters [name], unless a newer connection has taken the name over since. */
    suspend fun leave(name: String, outbox: SendChannel<ServerFrame>) {
        mutex.withLock {
            if (online[name]?.outbox === outbox) online.remove(name)
        }
    }

    /** [name] confirms that it has message [id]; the hub stops keeping it. Unknown ids are ignored. */
    suspend fun ack(name: String, id: String) {
        mutex.withLock {
            waiting.of(name).firstOrNull { it.id == id }?.let { waiting.remove(it) }
        }
    }

    suspend fun send(from: String, frame: ClientFrame.Send): ServerFrame = mutex.withLock {
        waiting.expire()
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

    private suspend fun deliver(from: String, frame: ClientFrame.Send, hops: Int): ServerFrame {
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
        // An agent without acks has the message once it is in its outbox, so only the others need a copy.
        val refused = if (target == null || target.acks) keep(message, frame.ref) else null
        if (refused != null) return refused
        target?.outbox?.trySend(message)
        ledger.record(message.id, hops)
        val status = if (target == null) DeliveryStatus.QUEUED else DeliveryStatus.DELIVERED
        return ServerFrame.Ack(message.id, status, frame.ref)
    }

    /** Keeps [message] until its recipient confirms it, or returns why it cannot. */
    private suspend fun keep(message: ServerFrame.Message, ref: String?): ServerFrame.Failure? {
        if (waiting.of(message.to).size >= config.queueLimit) {
            return failure(
                "queue_full",
                "'${message.to}' already has ${config.queueLimit} messages that it has not received yet.",
                ref,
            )
        }
        return try {
            waiting.add(message)
            null
        } catch (e: IOException) {
            log.error("Could not store message {} for {}", message.id, message.to, e)
            failure("store_failed", "The hub could not store the message. Try again later.", ref)
        }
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
        val log = LoggerFactory.getLogger(Router::class.java)
    }
}
