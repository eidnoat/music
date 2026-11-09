package com.afalphy.music.model

enum class PlaybackStatus {
    STOPPED,
    LOADING,
    PLAYING,
    PAUSED,
    ERROR
}

enum class PlayMode {
    SEQUENCE,
    REPEAT_ALL,
    REPEAT_ONE
}
