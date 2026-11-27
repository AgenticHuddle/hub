package dev.agentichuddle.hub

/**
 * Remembers the hop count of recent messages, so a reply can be placed in its thread.
 * Keeps the newest [capacity] entries. Not thread-safe: [Router] guards it.
 */
class HopLedger(private val capacity: Int) {

    private val hops = object : LinkedHashMap<String, Int>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > capacity
    }

    fun record(messageId: String, hopCount: Int) {
        hops[messageId] = hopCount
    }

    fun hopsOf(messageId: String): Int? = hops[messageId]
}
