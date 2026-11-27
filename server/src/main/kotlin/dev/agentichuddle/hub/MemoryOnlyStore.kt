package dev.agentichuddle.hub

/** Stores nothing: waiting messages live only in the [Router]'s memory, and a restart drops them. */
object MemoryOnlyStore : MessageStore {

    override fun load(): List<ServerFrame.Message> = emptyList()

    override fun save(message: ServerFrame.Message) = Unit

    override fun delete(message: ServerFrame.Message) = Unit
}
