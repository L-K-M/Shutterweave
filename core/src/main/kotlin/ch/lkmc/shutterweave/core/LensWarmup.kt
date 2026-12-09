package ch.lkmc.shutterweave.core

/** Waits for the reported physical camera to hold steady before starting a logical stream's measurement. */
class LensWarmup {
    companion object {
        const val PROFILE_MARKER = ":metering=lens-stable-v1"
        const val MIN_WARMUP_NS = 500_000_000L
        const val MIN_STABLE_NS = 400_000_000L
    }

    private var firstTimestamp: Long? = null
    private var lastTimestamp: Long? = null
    private var activeSince = 0L
    private val ids = linkedSetOf<String>()
    val observedIds: List<String> get() = ids.toList()
    var activeId: String? = null
        private set
    var results = 0
        private set
    var settled = false
        private set

    val elapsedNs: Long get() = (lastTimestamp ?: 0) - (firstTimestamp ?: 0)

    fun observe(timestampNs: Long, physicalId: String?): Boolean {
        if (lastTimestamp?.let { timestampNs <= it } == true) return settled
        if (firstTimestamp == null) firstTimestamp = timestampNs
        lastTimestamp = timestampNs
        results++
        if (physicalId != activeId) {
            activeId = physicalId
            activeSince = timestampNs
            if (physicalId != null && ids.size < 16) ids.add(physicalId)
        }
        settled = activeId != null && elapsedNs >= MIN_WARMUP_NS && timestampNs - activeSince >= MIN_STABLE_NS
        return settled
    }
}
