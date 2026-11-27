package dev.agentichuddle.hub

/**
 * Where the hub keeps the messages that their recipients have not confirmed yet, so they survive a restart.
 * [Router] keeps its own copy in memory and calls the store under its lock, one call at a time.
 */
interface MessageStore {

    /** Every stored message, oldest first. Called once, before the hub accepts connections. */
    fun load(): List<ServerFrame.Message>

    /** Stores [message]. Throws [java.io.IOException] if it could not. */
    fun save(message: ServerFrame.Message)

    /** Forgets [message]. A message the store does not know is ignored. */
    fun delete(message: ServerFrame.Message)
}
