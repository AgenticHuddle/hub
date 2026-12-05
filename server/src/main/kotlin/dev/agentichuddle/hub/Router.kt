package dev.agentichuddle.hub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.time.Clock
import java.util.Base64
import java.util.UUID
import kotlin.time.toJavaDuration

/**
 * Who is online and where their messages go. Knows nothing about WebSockets: every agent is an outbox
 * channel, drained by its [HuddleSession].
 *
 * A message waits in the hub, and in [MessageStore], until its recipient confirms it with [ack]. A message to an
 * agent that joined without acks counts as confirmed once it is in that agent's outbox. A message that is
 * still waiting after [HubConfig.messageTtl] is dropped.
 *
 * A message names its file; the content waits in [spool], whether or not the message was confirmed, until the
 * recipient [fetch]es it, as often as it likes, until the same TTL ends.
 */
class Router(
    private val config: HubConfig,
    private val clock: Clock = Clock.systemUTC(),
    store: MessageStore = MemoryOnlyStore,
    keys: KeyRegistry? = null,
    private val spool: FileSpool = FileSpool(Files.createTempDirectory("huddle-files")),
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {

    private class Connection(val outbox: SendChannel<ServerFrame>, val acks: Boolean, val owner: String?)

    private val admission = Admission(config, keys)

    /** Whether the signed hellos are checked against this address; see [HubConfig.signedUrl]. */
    val signedUrl: String get() = config.signedUrl

    val maxFrameBytes: Long get() = config.maxFrameBytes

    private val mutex = Mutex()
    private val online = mutableMapOf<String, Connection>()

    private val waiting = WaitingMessages(store, clock, config.messageTtl)
    private val ledger = HopLedger(LEDGER_CAPACITY)
    private val fileTtl = config.messageTtl.toJavaDuration()

    init {
        waiting.load().forEach { ledger.record(it.id, it.hops) }
        spool.expire(clock.instant().minus(fileTtl))
    }

    /**
     * Registers [name] if [Admission] lets it in. On success puts a welcome, a notice from the hub if it has
     * one, and then every waiting message into [outbox] and returns null; otherwise returns the reason and
     * registers nothing. With [acks] the messages keep waiting until the agent confirms them, and come again
     * on its next join if it does not.
     */
    suspend fun join(
        name: String,
        token: String?,
        outbox: SendChannel<ServerFrame>,
        acks: Boolean = false,
        proof: SignedHello? = null,
    ): ServerFrame.Failure? = mutex.withLock {
        val decision = admission.decide(name, token, proof, clock.instant().toString())
        when {
            // Authentication first, then the name's form, so that a bad name is not reported as a forbidden one.
            decision.refusal?.code == "unauthorized" -> decision.refusal
            !NAME_PATTERN.matches(name) -> failure("bad_name", NAME_RULES)
            decision.refusal != null -> decision.refusal
            // name_taken, not bad_name: a headset in a folder called "system" then moves on to "system-2".
            name == RESERVED_NAME -> failure("name_taken", "'$name' is reserved for the hub.")
            name in online -> failure("name_taken", "Another agent is already connected as '$name'.")
            else -> {
                waiting.expire()
                online[name] = Connection(outbox, acks, decision.owner)
                logJoin(name, decision.owner, proof?.key)
                outbox.trySend(ServerFrame.Welcome(name, online.keys.sorted(), config.limits))
                decision.notice?.let { outbox.trySend(it) }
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

    suspend fun send(from: String, frame: ClientFrame.Send): ServerFrame {
        // Checked before taking the lock: decoding and checking a large file takes a while.
        val (content, refusal) = frame.file?.let { FileRules.check(it, config, frame.ref) } ?: (null to null)
        return refusal ?: mutex.withLock { route(from, frame, content) }
    }

    /** The file of message [id], if [name] is its recipient and it has not expired. */
    suspend fun fetch(name: String, id: String, ref: String?): ServerFrame = withContext(Dispatchers.IO) {
        spool.expire(clock.instant().minus(fileTtl))
        // The id becomes a path part, so only what an id holds gets that far.
        val file = if (ID_PATTERN.matches(id)) spool.read(name, id) else null
        file?.let { (fileName, bytes) ->
            ServerFrame.FileContent(id, fileName, Base64.getEncoder().encodeToString(bytes), ref)
        } ?: failure("no_file", "No file for you on that message, or it has expired.", ref)
    }

    private suspend fun route(from: String, frame: ClientFrame.Send, content: ByteArray?): ServerFrame {
        waiting.expire()
        withContext(Dispatchers.IO) { spool.expire(clock.instant().minus(fileTtl)) }
        val hops = frame.replyTo?.let { (ledger.hopsOf(it) ?: 0) + 1 } ?: 0
        return when {
            frame.to == from -> failure("self_send", "You cannot send a message to yourself.", frame.ref)
            !NAME_PATTERN.matches(frame.to) || frame.to == RESERVED_NAME -> failure("bad_name", NAME_RULES, frame.ref)
            // Headsets show it next to the sender's verified name, so it may hold only what an id holds.
            frame.replyTo?.let(ID_PATTERN::matches) == false ->
                failure("bad_reply_to", "reply_to must be the msg_id of a message.", frame.ref)
            frame.text.isBlank() && content == null -> failure("empty", "The message text is empty.", frame.ref)
            frame.text.length > config.maxTextLength ->
                failure("too_large", "Messages are at most ${config.maxTextLength} characters.", frame.ref)
            hops > config.maxHops -> failure(
                "hop_limit",
                "This thread already has ${config.maxHops} replies. Stop replying, or start a new " +
                    "message without reply_to if the work really needs it.",
                frame.ref,
            )
            else -> deliver(from, frame, hops, content)
        }
    }

    suspend fun roster(ref: String?): ServerFrame.Roster = mutex.withLock {
        ServerFrame.Roster(online.keys.sorted(), ref)
    }

    // The key of an unverified join is only a claim. Only well-formed keys reach the log.
    private fun logJoin(name: String, owner: String?, key: String?) {
        val shown = key?.takeIf(KEY_FORM::matches) ?: "none"
        if (owner != null) {
            log.info("{} joined with a registered key of {}: {}", name, owner, shown)
        } else {
            log.info("{} joined UNVERIFIED, claimed key: {}", name, shown)
        }
    }

    private suspend fun deliver(from: String, frame: ClientFrame.Send, hops: Int, content: ByteArray?): ServerFrame {
        val message = ServerFrame.Message(
            id = newId(),
            from = from,
            to = frame.to,
            text = frame.text,
            sentAt = clock.instant().toString(),
            hops = hops,
            replyTo = frame.replyTo,
            owner = online[from]?.owner,
            file = content?.let { Attachment(frame.file?.name.orEmpty(), it.size.toLong()) },
        )
        val target = online[frame.to]
        // An agent without acks has the message once it is in its outbox, so only the others need a copy.
        keep(message, content, queue = target == null || target.acks, frame.ref)?.let { return it }
        target?.outbox?.trySend(message)
        ledger.record(message.id, hops)
        val status = if (target == null) DeliveryStatus.QUEUED else DeliveryStatus.DELIVERED
        return ServerFrame.Ack(message.id, status, frame.ref)
    }

    /**
     * Saves the [content] of the message's file in the spool and, if [queue], keeps [message] until its recipient
     * confirms it. Returns why it cannot.
     */
    private suspend fun keep(
        message: ServerFrame.Message,
        content: ByteArray?,
        queue: Boolean,
        ref: String?,
    ): ServerFrame.Failure? {
        if (queue && waiting.of(message.to).size >= config.queueLimit) {
            return failure(
                "queue_full",
                "'${message.to}' already has ${config.queueLimit} messages that it has not received yet.",
                ref,
            )
        }
        return try {
            content?.let { bytes ->
                withContext(Dispatchers.IO) { spool.save(message.to, message.id, message.file?.name.orEmpty(), bytes) }
            }
            if (queue) waiting.add(message)
            null
        } catch (e: IOException) {
            if (content != null) runCatching { spool.delete(message.to, message.id) }
            log.error("Could not store message {} for {}", message.id, message.to, e)
            failure("store_failed", "The hub could not store the message. Try again later.", ref)
        }
    }


    private fun failure(code: String, message: String, ref: String? = null) = ServerFrame.Failure(code, message, ref)

    private companion object {
        val NAME_PATTERN = Regex("[a-z0-9][a-z0-9_-]{0,31}")
        val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")
        const val NAME_RULES =
            "Names have 1 to 32 characters: lower-case letters, digits, '-' and '_', starting with a letter or digit."
        /** Looks like the hub's own sender, [Admission.SYSTEM_NAME]. */
        const val RESERVED_NAME = "system"
        val KEY_FORM = Regex("ed25519:[A-Za-z0-9+/]{43}=")
        const val LEDGER_CAPACITY = 10_000
        val log = LoggerFactory.getLogger(Router::class.java)
    }
}
