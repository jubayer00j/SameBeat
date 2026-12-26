package com.listen.samebeat.ui.components

import com.listen.samebeat.data.model.Track

data class QueueDragEntry(
    val stableKey: String,
    val track: Track
)

/**
 * Pure, allocation-light drag math for Up Next queue reordering.
 * Works smoothly on low-RAM Android 8.1+ devices with zero extra library dependencies.
 */
object QueueDragMath {

    fun assignStableKeys(queue: List<Track>): List<QueueDragEntry> {
        val seen = HashMap<String, Int>(queue.size)
        return queue.map { track ->
            val count = seen[track.id] ?: 0
            seen[track.id] = count + 1
            QueueDragEntry(
                stableKey = "${track.id}#$count",
                track = track
            )
        }
    }

    fun computeSwapTarget(
        currentIndex: Int,
        dragOffsetPx: Float,
        itemHeightPx: Float,
        totalItems: Int
    ): Int {
        if (itemHeightPx <= 0f || totalItems <= 1) return currentIndex
        val threshold = itemHeightPx * 0.5f
        return when {
            dragOffsetPx > threshold && currentIndex < totalItems - 1 -> currentIndex + 1
            dragOffsetPx < -threshold && currentIndex > 0 -> currentIndex - 1
            else -> currentIndex
        }
    }

    fun <T> moveItem(list: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
            return list
        }
        val mutable = list.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }
}
