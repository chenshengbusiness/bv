package dev.aaa1115910.bv.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Base64
import dev.aaa1115910.bv.BVApp
import dev.aaa1115910.bv.ui.state.PlayerUiState
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.zip.GZIPOutputStream

object PlaybackDiagnostics {
    private const val VERSION = 1
    private const val MAX_SESSIONS = 20
    private const val MAX_EVENTS_PER_SESSION = 60
    private const val QR_TARGET_LENGTH = 2200
    private const val PREFIX = "BVDIAG1:"

    private val lock = Any()
    private val sessions = mutableListOf<Session>()
    private var currentSessionId: Long = 0L
    private var nextSessionId: Long = 1L

    fun startSession(state: PlayerUiState, reason: String) {
        synchronized(lock) {
            finishCurrentLocked("superseded")

            val now = System.currentTimeMillis()
            val session = Session(
                id = nextSessionId++,
                startedAt = now,
                aid = state.aid,
                cid = state.cid,
                epid = state.epid,
                title = state.title.take(80),
                fromSeason = state.fromSeason,
                config = PlaybackConfigSnapshot.from(state)
            )
            session.events += EventRecord(0L, "start", reason)
            sessions += session
            currentSessionId = session.id
            trimLocked()
            writeLatestReportLocked()
        }
    }

    fun recordMediaResolved(state: PlayerUiState, videoUrl: String, audioUrl: String?) {
        synchronized(lock) {
            val session = currentSessionLocked() ?: return
            session.config = PlaybackConfigSnapshot.from(state)
            session.media = MediaSnapshot(
                width = state.videoWidth,
                height = state.videoHeight,
                videoHost = hostOf(videoUrl),
                audioHost = audioUrl?.let(::hostOf)
            )
            addEventLocked(session, "media", "${state.videoWidth}x${state.videoHeight}")
            writeLatestReportLocked()
        }
    }

    fun recordEvent(name: String, detail: String? = null) {
        synchronized(lock) {
            val session = currentSessionLocked() ?: return
            addEventLocked(session, name, detail?.take(240))
            writeLatestReportLocked()
        }
    }

    fun recordFirstFrame(width: Int, height: Int) {
        synchronized(lock) {
            val session = currentSessionLocked() ?: return
            session.firstFrameRendered = true
            if (width > 0 && height > 0) {
                session.media = (session.media ?: MediaSnapshot()).copy(width = width, height = height)
            }
            addEventLocked(session, "first_frame", "${width}x$height")
            writeLatestReportLocked()
        }
    }

    fun recordError(message: String) {
        synchronized(lock) {
            val session = currentSessionLocked() ?: return
            session.error = message.take(800)
            addEventLocked(session, "error", message.take(240))
            writeLatestReportLocked()
        }
    }

    fun finishCurrent(reason: String) {
        synchronized(lock) {
            finishCurrentLocked(reason)
            writeLatestReportLocked()
        }
    }

    fun encodedReport(): String {
        val json = synchronized(lock) {
            if (sessions.isEmpty()) {
                latestReportFile().takeIf { it.exists() }?.readText(Charsets.UTF_8)
                    ?: buildReportJsonLocked()
            } else {
                var includeCount = sessions.size.coerceAtLeast(1)
                var candidate = buildReportJsonLocked(includeCount)
                while (includeCount > 1 && encodeJson(candidate).length > QR_TARGET_LENGTH) {
                    includeCount--
                    candidate = buildReportJsonLocked(includeCount)
                }
                candidate
            }
        }
        return encodeJson(json)
    }

    private fun encodeJson(json: String): String {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { gzip ->
            gzip.write(json.toByteArray(Charsets.UTF_8))
        }
        val encoded = Base64.encodeToString(
            output.toByteArray(),
            Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING
        )
        return PREFIX + encoded
    }

    fun latestReportFile(): File {
        val dir = File(BVApp.context.filesDir, "diagnostics")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "playback_diagnostics.json")
    }

    private fun currentSessionLocked(): Session? {
        return sessions.lastOrNull { it.id == currentSessionId }
    }

    private fun addEventLocked(session: Session, name: String, detail: String? = null) {
        val relativeTime = System.currentTimeMillis() - session.startedAt
        session.events += EventRecord(relativeTime, name, detail)
        if (session.events.size > MAX_EVENTS_PER_SESSION) {
            session.events.removeAt(0)
        }
    }

    private fun finishCurrentLocked(reason: String) {
        val session = currentSessionLocked() ?: return
        if (session.endedAt == null) {
            session.endedAt = System.currentTimeMillis()
            addEventLocked(session, "finish", reason)
        }
        currentSessionId = 0L
    }

    private fun trimLocked() {
        while (sessions.size > MAX_SESSIONS) {
            sessions.removeAt(0)
        }
    }

    private fun writeLatestReportLocked() {
        runCatching {
            val file = latestReportFile()
            file.writeText(buildReportJsonLocked(), Charsets.UTF_8)
        }
    }

    private fun buildReportJsonLocked(sessionCount: Int = sessions.size): String {
        val reportSessions = sessions.takeLast(sessionCount)
        return buildString {
            append('{')
            append("\"v\":").append(VERSION).append(',')
            append("\"created\":").append(System.currentTimeMillis()).append(',')
            append("\"device\":").append(deviceJson()).append(',')
            append("\"currentPrefs\":").append(currentPrefsJson()).append(',')
            append("\"sessions\":[")
            reportSessions.forEachIndexed { index, session ->
                if (index > 0) append(',')
                append(session.toJson())
            }
            append(']')
            append('}')
        }
    }

    private fun deviceJson(): String {
        val context = BVApp.context
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }

        val memoryInfo = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
            ?.getMemoryInfo(memoryInfo)
        val metrics = context.resources.displayMetrics

        return buildString {
            append('{')
            field("app", packageInfo.versionName ?: "")
            append(",\"vc\":").append(versionCode)
            append(",")
            field("sdk", Build.VERSION.SDK_INT.toString())
            append(",")
            field("release", Build.VERSION.RELEASE ?: "")
            append(",")
            field("manufacturer", Build.MANUFACTURER ?: "")
            append(",")
            field("brand", Build.BRAND ?: "")
            append(",")
            field("model", Build.MODEL ?: "")
            append(",")
            field("device", Build.DEVICE ?: "")
            append(",\"abis\":[")
            Build.SUPPORTED_ABIS.forEachIndexed { index, abi ->
                if (index > 0) append(',')
                quoted(abi)
            }
            append(']')
            append(",\"screen\":\"").append(metrics.widthPixels).append('x').append(metrics.heightPixels).append('"')
            append(",\"memAvailMb\":").append(memoryInfo.availMem / 1024 / 1024)
            append(",\"memTotalMb\":").append(memoryInfo.totalMem / 1024 / 1024)
            append(",\"lowMem\":").append(memoryInfo.lowMemory)
            append('}')
        }
    }

    private fun currentPrefsJson(): String {
        return PlaybackConfigSnapshot.from(null).toJson()
    }

    private fun hostOf(url: String): String {
        return runCatching {
            val uri = URI(url)
            uri.host ?: uri.authority ?: "unknown"
        }.getOrDefault("invalid")
    }

    private data class Session(
        val id: Long,
        val startedAt: Long,
        val aid: Long,
        val cid: Long,
        val epid: Int?,
        val title: String,
        val fromSeason: Boolean,
        var config: PlaybackConfigSnapshot,
        var media: MediaSnapshot? = null,
        var firstFrameRendered: Boolean = false,
        var error: String? = null,
        var endedAt: Long? = null,
        val events: MutableList<EventRecord> = mutableListOf()
    ) {
        fun toJson(): String = buildString {
            append('{')
            append("\"id\":").append(id)
            append(",\"ts\":").append(startedAt)
            endedAt?.let { append(",\"end\":").append(it) }
            append(",\"aid\":").append(aid)
            append(",\"cid\":").append(cid)
            epid?.let { append(",\"epid\":").append(it) }
            append(",")
            field("title", title)
            append(",\"season\":").append(fromSeason)
            append(",\"cfg\":").append(config.toJson())
            media?.let { append(",\"media\":").append(it.toJson()) }
            append(",\"firstFrame\":").append(firstFrameRendered)
            error?.let {
                append(",")
                field("err", it)
            }
            append(",\"events\":[")
            events.forEachIndexed { index, event ->
                if (index > 0) append(',')
                append(event.toJson())
            }
            append(']')
            append('}')
        }
    }

    private data class PlaybackConfigSnapshot(
        val api: String,
        val quality: Int,
        val qualityName: String,
        val videoCodec: String,
        val audio: String,
        val dynamicLoadControl: Boolean,
        val tunneling: Boolean,
        val codecHighPriority: Boolean,
        val smartGc: Boolean,
        val smartHighestQuality: Boolean,
        val ffmpegAudio: Boolean,
        val softwareVideo: Boolean,
        val proxy: Boolean
    ) {
        fun toJson(): String = buildString {
            append('{')
            field("api", api)
            append(",\"q\":").append(quality)
            append(",")
            field("qn", qualityName)
            append(",")
            field("vc", videoCodec)
            append(",")
            field("a", audio)
            append(",\"dlc\":").append(dynamicLoadControl)
            append(",\"tun\":").append(tunneling)
            append(",\"hp\":").append(codecHighPriority)
            append(",\"gc\":").append(smartGc)
            append(",\"hq\":").append(smartHighestQuality)
            append(",\"ff\":").append(ffmpegAudio)
            append(",\"sw\":").append(softwareVideo)
            append(",\"proxy\":").append(proxy)
            append('}')
        }

        companion object {
            fun from(state: PlayerUiState?): PlaybackConfigSnapshot {
                val mediaProfile = state?.mediaProfileState
                return PlaybackConfigSnapshot(
                    api = Prefs.apiType.name,
                    quality = mediaProfile?.qualityId ?: Prefs.defaultQuality.code,
                    qualityName = state?.availableQuality?.get(mediaProfile?.qualityId)
                        ?: Prefs.defaultQuality.name,
                    videoCodec = mediaProfile?.videoCodec?.name ?: Prefs.defaultVideoCodec.name,
                    audio = mediaProfile?.audio?.name ?: Prefs.defaultAudio.name,
                    dynamicLoadControl = Prefs.enableDynamicLoadControl,
                    tunneling = Prefs.enableTunneling,
                    codecHighPriority = Prefs.enableMediaCodecHighPriority,
                    smartGc = Prefs.enableSmartGcBeforePlay,
                    smartHighestQuality = Prefs.enableSmartHighestQuality,
                    ffmpegAudio = Prefs.enableFfmpegAudioRenderer,
                    softwareVideo = Prefs.enableSoftwareVideoDecoder,
                    proxy = Prefs.enableProxy
                )
            }
        }
    }

    private data class MediaSnapshot(
        val width: Int = 0,
        val height: Int = 0,
        val videoHost: String = "",
        val audioHost: String? = null
    ) {
        fun toJson(): String = buildString {
            append('{')
            append("\"w\":").append(width)
            append(",\"h\":").append(height)
            append(",")
            field("vh", videoHost)
            audioHost?.let {
                append(",")
                field("ah", it)
            }
            append('}')
        }
    }

    private data class EventRecord(
        val relativeTimeMs: Long,
        val name: String,
        val detail: String? = null
    ) {
        fun toJson(): String = buildString {
            append('{')
            append("\"t\":").append(relativeTimeMs)
            append(",")
            field("n", name)
            detail?.let {
                append(",")
                field("d", it)
            }
            append('}')
        }
    }
}

private fun StringBuilder.field(name: String, value: String) {
    quoted(name)
    append(':')
    quoted(value)
}

private fun StringBuilder.quoted(value: String) {
    append('"')
    value.forEach { ch ->
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(ch)
        }
    }
    append('"')
}
