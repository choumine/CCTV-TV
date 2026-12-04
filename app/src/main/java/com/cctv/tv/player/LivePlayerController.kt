package com.cctv.tv.player

import com.cctv.tv.model.QualityOption
import com.cctv.tv.model.TvChannel

enum class PlaybackState {
    IDLE,
    LOADING,
    BUFFERING,
    PLAYING,
    VIP_REQUIRED,
    ERROR,
}

data class PlayerCallbacks(
    val onChannelsExtracted: (channels: List<TvChannel>) -> Unit,
    val onNowPlayingUpdated: (pid: String, programTitle: String) -> Unit,
    val onQualityStateChanged: (
        activeFn: String,
        activeLabel: String,
        options: List<QualityOption>,
    ) -> Unit,
    val onStateChanged: (state: PlaybackState, detail: String?) -> Unit,
)

interface LivePlayerController {
    fun loadTvHomeAutoCctv13()
    fun switchToChannel(channel: TvChannel)
    fun selectQuality(option: QualityOption)
    fun reload()
    fun onResume()
    fun onPause()
    fun destroy()
}
