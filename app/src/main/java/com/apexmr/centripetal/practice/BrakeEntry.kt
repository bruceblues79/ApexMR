package com.apexmr.centripetal.practice

private const val BRAKE_ENTRY_CURL_LIMIT = 0.74f
private const val ENTRY_EXTENSION_NS = 35_000_000L
private const val ENTRY_MIN_EXTENSION = 0.05f
private const val REGRIP_CURL_RISE = 0.05f
private const val REGRIP_TREND_NS = 75_000_000L

internal class BrakeEntry(private val allowExtension: Boolean) {
    private data class EntrySample(val receivedNs: Long, val indexCurl: Float)

    private var outside: EntrySample? = null
    private var pending: EntrySample? = null
    private val returnApproach = ArrayDeque<EntrySample>()

    fun advance(now: Long, inside: Boolean?, palmNear: Boolean, indexCurl: Float,
                supported: Boolean, gripHeld: Boolean, protectClosingSweep: Boolean = false): Boolean {
        if (!protectClosingSweep || !palmNear || inside == null) returnApproach.clear()
        val previousOutside = outside?.takeIf { now - it.receivedNs in 1..GRIP_SAMPLE_MAX_AGE_NS }
        if (previousOutside == null && outside?.receivedNs != now) returnApproach.clear()
        while (returnApproach.firstOrNull()?.let { now - it.receivedNs > REGRIP_TREND_NS } == true)
            returnApproach.removeFirst()
        val entered = inside == true && palmNear && previousOutside != null
        outside = if (inside == false && palmNear) EntrySample(now, indexCurl) else null
        val sweepsInWhileClosing = protectClosingSweep && previousOutside != null &&
            indexCurl >= previousOutside.indexCurl &&
            returnApproach.any { indexCurl - it.indexCurl >= REGRIP_CURL_RISE }
        if (protectClosingSweep && outside != null &&
            (returnApproach.lastOrNull()?.receivedNs ?: Long.MIN_VALUE) < now)
            returnApproach.addLast(EntrySample(now, indexCurl))
        val ready = supported && indexCurl < BRAKE_ENTRY_CURL_LIMIT
        val canWait = allowExtension && inside == true && palmNear && supported && gripHeld
        val waiting = pending?.takeIf { canWait && now - it.receivedNs in 1..ENTRY_EXTENSION_NS }
        val dock = ready && (entered && !sweepsInWhileClosing ||
            waiting?.let { it.indexCurl - indexCurl >= ENTRY_MIN_EXTENSION } == true)
        pending = when {
            dock || !canWait -> null
            entered && indexCurl >= BRAKE_ENTRY_CURL_LIMIT -> EntrySample(now, indexCurl)
            else -> waiting
        }
        return dock
    }

    fun clear() {
        outside = null
        pending = null
        returnApproach.clear()
    }
}
