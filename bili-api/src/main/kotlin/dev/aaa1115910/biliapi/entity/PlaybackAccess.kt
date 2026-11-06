package dev.aaa1115910.biliapi.entity

/** 当前账号当次播放响应的权限证据，不应作为视频属性持久化。 */
enum class PlaybackAccess { Full, Preview, Denied, Unknown }
