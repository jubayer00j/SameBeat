package com.listen.samebeat.data.remote

/**
 * Pure JVM-testable retention & deletion policy for the ephemeral RTDB `chatRelay` queue.
 * Keeps Firebase Spark Free Plan storage near 0 bytes by deleting relay nodes immediately
 * once all active room members acknowledge delivery, with TTL and queue-cap safety nets.
 */
object ChatRelayPolicy {
    const val MAX_RELAY_AGE_MS: Long = 24L * 60L * 60L * 1000L
    const val MAX_UNACKED_ITEMS: Int = 40
    const val MAX_CIPHERTEXT_B64_CHARS: Int = 140_000

    data class RelayItemMeta(
        val id: String,
        val createdAtMs: Long,
        val ackedUids: Set<String>
    )

    fun shouldDeleteRelayNode(
        ackedUids: Set<String>,
        activeMemberUids: Set<String>,
        createdAtMs: Long,
        nowMs: Long,
        maxAgeMs: Long = MAX_RELAY_AGE_MS
    ): Boolean {
        if (createdAtMs > 0L && (nowMs - createdAtMs) >= maxAgeMs) return true
        if (activeMemberUids.isEmpty()) return true
        return activeMemberUids.all { it in ackedUids }
    }

    fun findPrunableRelayIds(
        items: List<RelayItemMeta>,
        activeMemberUids: Set<String>,
        nowMs: Long,
        maxAgeMs: Long = MAX_RELAY_AGE_MS,
        maxUnackedItems: Int = MAX_UNACKED_ITEMS
    ): Set<String> {
        if (items.isEmpty()) return emptySet()
        val prunable = linkedSetOf<String>()
        val remaining = ArrayList<RelayItemMeta>(items.size)

        for (item in items) {
            if (shouldDeleteRelayNode(item.ackedUids, activeMemberUids, item.createdAtMs, nowMs, maxAgeMs)) {
                prunable.add(item.id)
            } else {
                remaining.add(item)
            }
        }

        val safeCap = maxUnackedItems.coerceAtLeast(0)
        if (remaining.size > safeCap) {
            remaining.sortWith(compareBy<RelayItemMeta> { it.createdAtMs }.thenBy { it.id })
            val overflow = remaining.size - safeCap
            for (i in 0 until overflow) {
                prunable.add(remaining[i].id)
            }
        }
        return prunable
    }
}
