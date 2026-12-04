package com.cctv.tv.ui

object ChannelNavigator {

    fun previousIndex(currentIndex: Int, totalCount: Int): Int {
        if (totalCount <= 0) return -1
        val safe = currentIndex.coerceIn(0, totalCount - 1)
        return (safe - 1 + totalCount) % totalCount
    }

    fun nextIndex(currentIndex: Int, totalCount: Int): Int {
        if (totalCount <= 0) return -1
        val safe = currentIndex.coerceIn(0, totalCount - 1)
        return (safe + 1) % totalCount
    }

    /**
     * Resolves a 1-based channel number entered via remote numeric keys to a 0-based index,
     * or null if the number is out of bounds.
     */
    fun resolveChannelNumber(channelNumber: Int, totalCount: Int): Int? {
        if (totalCount <= 0) return null
        return if (channelNumber in 1..totalCount) channelNumber - 1 else null
    }
}
