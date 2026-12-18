package com.apexmr.centripetal.practice

private const val BRAKE_ENTRY_CURL_LIMIT = 0.74f
private const val ENTRY_EXTENSION_NS = 35_000_000L
private const val ENTRY_MIN_EXTENSION = 0.05f

internal class BrakeEntry(private val allowExtension: Boolean) {
    private data class PendingEntry(val receivedNs: Long, val indexCurl: Float)

    private var outsideAt: Long? = null
    private var pending: PendingEntry? = null

    fun advance(now: Long, inside: Boolean?, palmNear: Boolean, indexCurl: Float,
                supported: Boolean, gripHeld: Boolean): Boolean {
        val entered = inside == true && palmNear &&
            outsideAt?.let { now - it in 1..GRIP_SAMPLE_MAX_AGE_NS } == true
        outsideAt = now.takeIf { inside == false && palmNear }
        val ready = supported && indexCurl < BRAKE_ENTRY_CURL_LIMIT
        val canWait = allowExtension && inside == true && palmNear && supported && gripHeld
        val waiting = pending?.takeIf { canWait && now - it.receivedNs in 1..ENTRY_EXTENSION_NS }
        val dock = ready && (entered || waiting?.let { it.indexCurl - indexCurl >= ENTRY_MIN_EXTENSION } == true)
        pending = when {
            dock || !canWait -> null
            entered && indexCurl >= BRAKE_ENTRY_CURL_LIMIT -> PendingEntry(now, indexCurl)
            else -> waiting
        }
        return dock
    }

    fun clear() {
        outsideAt = null
        pending = null
    }
}
