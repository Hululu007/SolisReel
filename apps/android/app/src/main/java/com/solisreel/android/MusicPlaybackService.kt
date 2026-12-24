package com.solisreel.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.solisreel.android.core.SolisNative
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.random.Random

enum class MusicPlayMode {
    SEQUENCE,
    REPEAT_ONE,
    SHUFFLE
}

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val trans: String = ""
)

data class MusicPlaybackState(
    val active: Boolean = false,
    val session: PlayerSession? = null,
    val currentIndex: Int = 0,
    val trackTitle: String = "",
    val artist: String = "",
    val album: String = "",
    val coverUrl: String = "",
    val qualityLabel: String = "",
    val actualQualityKey: String = "",
    val unavailableQualityKeys: Set<String> = emptySet(),
    val trackSupportedQualityKeys: Set<String> = emptySet(),
    val isPlaying: Boolean = false,
    val isResolving: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playMode: MusicPlayMode = MusicPlayMode.SEQUENCE,
    val lyrics: List<LyricLine> = emptyList(),
    val lyricsLoading: Boolean = false,
    val errorMsg: String? = null,
    val autoSwitchToVideoSession: PlayerSession? = null,
    val downloadingTrackUrls: Set<String> = emptySet()
)

fun isLikelyAudioUrl(url: String): Boolean {
    val clean = url.trim().lowercase().substringBefore('?').substringBefore('#')
    if (clean.startsWith("lxplay://")) return true
    val audioExts = listOf(".mp3", ".flac", ".wav", ".aac", ".m4a", ".ogg", ".opus", ".ape")
    return audioExts.any { clean.endsWith(it) }
}

fun isLikelyVideoUrl(url: String): Boolean {
    val clean = url.trim().lowercase().substringBefore('?').substringBefore('#')
    val videoExts = listOf(".mp4", ".m3u8", ".mkv", ".flv", ".ts", ".webm", ".mov", ".avi", ".m4v")
    return videoExts.any { clean.endsWith(it) }
}

fun isMusicSession(session: PlayerSession): Boolean {
    if (session.isLive) return false
    val epUrl = session.episodes.getOrNull(session.currentIndex)?.url.orEmpty().trim()
    val direct = session.directUrl.trim()
    val urlToCheck = epUrl.ifBlank { direct }.lowercase()
    if (urlToCheck.startsWith("lxplay://")) return true
    val cleanUrl = urlToCheck.substringBefore('?').substringBefore('#')
    val audioExts = listOf(".mp3", ".flac", ".wav", ".aac", ".m4a", ".ogg", ".opus", ".ape")
    if (audioExts.any { cleanUrl.endsWith(it) }) return true
    val route = session.routeName.lowercase()
    val musicKeywords = listOf("音乐", "flac", "无损", "320k", "128k", "音质", "听书", "播客")
    if (musicKeywords.any { route.contains(it) }) return true
    return false
}

private data class ParsedLxMeta(
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String,
    val quality: String,
    val qualityKey: String = "",
    val supportedQualities: Set<String> = emptySet(),
    val platform: String,
    val songId: String
)

internal fun normalizeQualityKey(raw: String): String {
    val s = raw.trim().lowercase()
    return when {
        s == "master" || s.contains("母带") -> "master"
        s == "atmos_plus" || s.contains("全景声+") -> "atmos_plus"
        s == "atmos" || s.contains("全景声") -> "atmos"
        s == "flac24bit" || s == "hires" || s.contains("hi-res") || s.contains("hires") || s.contains("24bit") -> "hires"
        s == "flac" || s.contains("flac") || s.contains("无损") -> "flac"
        s == "320k" || s.contains("320") || s.contains("高品") -> "320k"
        s == "128k" || s.contains("128") || s.contains("标准") -> "128k"
        else -> s
    }
}

internal fun formatQualityKeyLabel(rawKey: String): String {
    return when (normalizeQualityKey(rawKey)) {
        "master" -> "母带"
        "atmos_plus" -> "全景声+"
        "atmos" -> "全景声"
        "hires" -> "Hi-Res"
        "flac" -> "FLAC"
        "320k" -> "320K"
        "128k" -> "128K"
        else -> rawKey.trim().uppercase()
    }
}

internal fun extractRouteQualityKey(routeName: String): String? {
    val s = routeName.trim().lowercase()
    return when {
        s.contains("母带") || s.contains("master") -> "master"
        s.contains("全景声+") || s.contains("atmos_plus") -> "atmos_plus"
        s.contains("全景声") || s.contains("atmos") -> "atmos"
        s.contains("hi-res") || s.contains("hires") || s.contains("flac24") -> "hires"
        s.contains("flac") || s.contains("无损") -> "flac"
        s.contains("320k") || s.contains("320") || s.contains("高品") -> "320k"
        s.contains("128k") || s.contains("128") || s.contains("标准") -> "128k"
        else -> null
    }
}

private fun normalizeMusicCoverUrl(raw: String): String {
    var u = raw.trim()
    if (u.isEmpty()) return ""
    if (u.startsWith("//")) u = "https:$u"
    if (u.startsWith("https://", ignoreCase = true) && u.contains("kwcdn.kuwo.cn", ignoreCase = true)) {
        u = "http://" + u.substring("https://".length)
    }
    return u
}

private fun parseLxPlayMetadata(rawUrl: String, fallbackTitle: String, fallbackCover: String, routeName: String): ParsedLxMeta {
    val trimmed = rawUrl.trim()
    if (trimmed.startsWith("lxplay://", ignoreCase = true)) {
        runCatching {
            val b64 = trimmed.removePrefix("lxplay://").trim()
            val bytes = Base64.decode(b64, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val spec = JSONObject(String(bytes, Charsets.UTF_8))
            val info = spec.optJSONObject("musicInfo") ?: JSONObject()
            val name = info.optString("name").ifBlank { fallbackTitle }
            val singer = info.optString("singer").ifBlank { info.optString("artist") }
            val album = info.optString("albumName").ifBlank { info.optString("album") }
            val pic = normalizeMusicCoverUrl(info.optString("pic").ifBlank { fallbackCover })
            val rawQ = spec.optString("quality").trim()
            val qKey = normalizeQualityKey(rawQ.ifBlank { routeName })
            val quality = formatQualityKeyLabel(qKey).ifBlank { routeName }
            val supportedSet = LinkedHashSet<String>()
            val typesObj = info.optJSONObject("_types")
            if (typesObj != null) {
                val tk = typesObj.keys()
                while (tk.hasNext()) {
                    val k = tk.next()
                    val v = typesObj.opt(k)
                    if (v != null && v != JSONObject.NULL) {
                        val nk = normalizeQualityKey(k)
                        if (nk.isNotBlank()) supportedSet.add(nk)
                    }
                }
            }
            val platform = spec.optString("source").ifBlank { info.optString("source") }
            val songId = info.optString("songmid").ifBlank { info.optString("id") }
            return ParsedLxMeta(
                title = name,
                artist = singer,
                album = album,
                coverUrl = pic,
                quality = quality,
                qualityKey = qKey,
                supportedQualities = supportedSet,
                platform = platform,
                songId = songId
            )
        }
    }
    val parts = fallbackTitle.split(" - ", limit = 2)
    val guessedArtist = if (parts.size == 2) parts[0].trim() else ""
    val guessedTitle = if (parts.size == 2) parts[1].trim() else fallbackTitle
    return ParsedLxMeta(
        title = guessedTitle.ifBlank { "未知曲目" },
        artist = guessedArtist,
        album = "",
        coverUrl = normalizeMusicCoverUrl(fallbackCover),
        quality = routeName.ifBlank { "音频" },
        platform = "",
        songId = ""
    )
}

private fun parseLrcText(rawLrc: String, rawTrans: String = ""): List<LyricLine> {
    if (rawLrc.isBlank()) return emptyList()
    val timeRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    val transMap = HashMap<Long, String>()
    if (rawTrans.isNotBlank()) {
        for (line in rawTrans.lines()) {
            val matches = timeRegex.findAll(line).toList()
            if (matches.isEmpty()) continue
            val content = line.replace(timeRegex, "").trim()
            if (content.isBlank()) continue
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val fracStr = m.groupValues[3]
                val ms = when (fracStr.length) {
                    0 -> 0L
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    else -> fracStr.take(3).toLongOrNull() ?: 0L
                }
                transMap[min * 60_000L + sec * 1_000L + ms] = content
            }
        }
    }

    val result = ArrayList<LyricLine>()
    for (line in rawLrc.lines()) {
        val matches = timeRegex.findAll(line).toList()
        if (matches.isEmpty()) continue
        val content = line.replace(timeRegex, "").trim()
        if (content.isBlank()) continue
        for (m in matches) {
            val min = m.groupValues[1].toLongOrNull() ?: 0L
            val sec = m.groupValues[2].toLongOrNull() ?: 0L
            val fracStr = m.groupValues[3]
            val ms = when (fracStr.length) {
                0 -> 0L
                1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                else -> fracStr.take(3).toLongOrNull() ?: 0L
            }
            val ts = min * 60_000L + sec * 1_000L + ms
            result.add(LyricLine(ts, content, transMap[ts].orEmpty()))
        }
    }
    return result.sortedBy { it.timeMs }
}

private data class MusicVisualsData(
    val coverUrl: String = "",
    val album: String = "",
    val lyrics: List<LyricLine> = emptyList()
)

private fun httpGetUtf8(urlStr: String, referer: String? = null, timeoutMs: Int = 6000): String? {
    return runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
        }
        if (conn.responseCode in 200..299) {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } else null
    }.getOrNull()
}

private fun fetchNetEaseDetailAndLyrics(songId: String): MusicVisualsData {
    var cover = ""
    var album = ""
    var lyrics: List<LyricLine> = emptyList()

    httpGetUtf8("https://music.163.com/api/song/detail/?ids=[$songId]", "https://music.163.com/")?.let { body ->
        runCatching {
            val song = JSONObject(body).optJSONArray("songs")?.optJSONObject(0)
            val alb = song?.optJSONObject("album")
            val pic = alb?.optString("picUrl").orEmpty().trim().replace("http://", "https://")
            if (pic.isNotBlank()) cover = pic
            val albName = alb?.optString("name").orEmpty().trim()
            if (albName.isNotBlank()) album = albName
        }
    }

    httpGetUtf8("https://music.163.com/api/song/lyric?id=$songId&lv=1&tv=1", "https://music.163.com/")?.let { body ->
        runCatching {
            val json = JSONObject(body)
            val lrc = json.optJSONObject("lrc")?.optString("lyric").orEmpty()
            val tlyric = json.optJSONObject("tlyric")?.optString("lyric").orEmpty()
            lyrics = parseLrcText(lrc, tlyric)
        }
    }

    return MusicVisualsData(coverUrl = cover, album = album, lyrics = lyrics)
}

private fun fetchKugouLyricsAndMeta(query: String): MusicVisualsData? {
    val encQ = URLEncoder.encode(query, "UTF-8")
    val sBody = httpGetUtf8("http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword=$encQ&page=1&pagesize=4", null, 4500) ?: return null
    val song = runCatching { JSONObject(sBody).optJSONObject("data")?.optJSONArray("info")?.optJSONObject(0) }.getOrNull() ?: return null
    val hash = song.optString("hash").trim()
    val durMs = song.optLong("duration", 0L) * 1000L
    val album = song.optString("album_name").trim()
    val krcBody = httpGetUtf8("http://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=$encQ&duration=$durMs&hash=$hash", null, 4500) ?: return null
    val cand = runCatching { JSONObject(krcBody).optJSONArray("candidates")?.optJSONObject(0) }.getOrNull() ?: return null
    val id = cand.optString("id").trim()
    val key = cand.optString("accesskey").trim()
    if (id.isBlank() || key.isBlank()) return null
    val dlBody = httpGetUtf8("http://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$key&fmt=lrc&charset=utf8", null, 4500) ?: return null
    val b64 = runCatching { JSONObject(dlBody).optString("content") }.getOrNull().orEmpty()
    if (b64.isBlank()) return null
    val lrcText = runCatching { String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8) }.getOrNull().orEmpty()
    val parsed = parseLrcText(lrcText, "")
    return if (parsed.isNotEmpty()) MusicVisualsData(coverUrl = "", album = album, lyrics = parsed) else null
}

private fun fetchQqLyricsAndMeta(query: String): MusicVisualsData? {
    val encQ = URLEncoder.encode(query, "UTF-8")
    val sBody = httpGetUtf8("https://c.y.qq.com/soso/fcgi-bin/client_search_cp?p=1&n=4&w=$encQ&format=json", "https://y.qq.com/", 4500) ?: return null
    val song = runCatching { JSONObject(sBody).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")?.optJSONObject(0) }.getOrNull() ?: return null
    val mid = song.optString("songmid").trim()
    if (mid.isBlank()) return null
    val album = song.optString("albumname").trim()
    val albumMid = song.optString("albummid").trim()
    val cover = if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumMid.jpg" else ""
    val lBody = httpGetUtf8("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$mid&format=json&nobase64=1", "https://y.qq.com/", 4500) ?: return null
    val lJson = runCatching { JSONObject(lBody) }.getOrNull() ?: return null
    val lrc = lJson.optString("lyric")
    val trans = lJson.optString("trans")
    val parsed = parseLrcText(lrc, trans)
    return if (parsed.isNotEmpty() || cover.isNotBlank()) MusicVisualsData(coverUrl = cover, album = album, lyrics = parsed) else null
}

private fun fetchKuwoLyricsAndMeta(query: String): MusicVisualsData? {
    val encQ = URLEncoder.encode(query, "UTF-8")
    val sBody = httpGetUtf8("http://search.kuwo.cn/r.s?all=$encQ&ft=music&rformat=json&encoding=utf8&rn=4&pn=0&vipver=1&client=kt", null, 4500) ?: return null
    val rid = Regex("MUSIC_(\\d+)").find(sBody)?.groupValues?.getOrNull(1).orEmpty()
    if (rid.isBlank()) return null
    val lBody = httpGetUtf8("http://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=$rid", null, 4500) ?: return null
    val data = runCatching { JSONObject(lBody).optJSONObject("data") }.getOrNull() ?: return null
    val info = data.optJSONObject("songinfo")
    val cover = info?.optString("pic").orEmpty().trim()
    val album = info?.optString("album").orEmpty().trim()
    val arr = data.optJSONArray("lrclist") ?: return null
    val lines = mutableListOf<LyricLine>()
    for (i in 0 until arr.length()) {
        val row = arr.optJSONObject(i) ?: continue
        val text = row.optString("lineLyric").trim()
        val timeSec = row.optString("time").toDoubleOrNull() ?: continue
        if (text.isNotBlank()) {
            lines.add(LyricLine(timeMs = (timeSec * 1000.0).toLong().coerceAtLeast(0L), text = text))
        }
    }
    return if (lines.isNotEmpty() || cover.isNotBlank()) MusicVisualsData(coverUrl = cover, album = album, lyrics = lines.sortedBy { it.timeMs }) else null
}

private fun fetchMiguLyricsAndMeta(query: String): MusicVisualsData? {
    val encQ = URLEncoder.encode(query, "UTF-8")
    val sBody = httpGetUtf8("https://pd.musicapp.migu.cn/MIGUM3.0/v1.0/content/search_all.do?text=$encQ&pageNo=1&pageSize=3&searchSwitch=%7B%22song%22%3A1%7D", null, 4500) ?: return null
    val arr = runCatching { JSONObject(sBody).optJSONObject("songResultData")?.optJSONArray("result") }.getOrNull() ?: return null
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val lrcUrl = item.optString("lyricUrl").trim()
        if (!lrcUrl.startsWith("http")) continue
        val lrcRaw = httpGetUtf8(lrcUrl, null, 4500) ?: continue
        val parsed = parseLrcText(lrcRaw, "")
        val imgs = item.optJSONArray("imgItems")
        val cover = imgs?.optJSONObject((imgs.length() - 1).coerceAtLeast(0))?.optString("img").orEmpty().trim()
        if (parsed.isNotEmpty()) return MusicVisualsData(coverUrl = cover, album = "", lyrics = parsed)
    }
    return null
}

private fun fetchMusicVisualsSync(meta: ParsedLxMeta): MusicVisualsData {
    var bestCover = ""
    var bestAlbum = ""
    var bestLyrics: List<LyricLine> = emptyList()

    val cleanTitle = meta.title.replace(Regex("""\s*[(\[（【].*?[)\]）】]"""), "").trim().ifBlank { meta.title.trim() }
    val cleanArtist = meta.artist.split("/", "、", ",").firstOrNull()?.trim().orEmpty()
    val query = listOf(cleanArtist, cleanTitle).filter { it.isNotBlank() }.joinToString(" ").trim()

    fun mergeResult(res: MusicVisualsData?) {
        if (res == null) return
        if (bestCover.isBlank() && res.coverUrl.isNotBlank()) bestCover = res.coverUrl
        if (bestAlbum.isBlank() && res.album.isNotBlank()) bestAlbum = res.album
        if (bestLyrics.isEmpty() && res.lyrics.isNotEmpty()) bestLyrics = res.lyrics
    }

    // 1. 按当前播放线路平台优先匹配同平台歌词（酷狗/QQ/酷我/网易/咪咕），避免跨平台版本差异导致歌词不同步
    val plat = meta.platform.lowercase()
    val order = when (plat) {
        "kg", "kugou" -> listOf("kg", "qq", "wy", "kw", "mg")
        "tx", "qq" -> listOf("qq", "kg", "wy", "kw", "mg")
        "kw", "kuwo" -> listOf("kw", "kg", "qq", "wy", "mg")
        "mg", "migu" -> listOf("mg", "kg", "qq", "wy", "kw")
        else -> listOf("wy", "kg", "qq", "kw", "mg")
    }

    if (plat == "wy" && meta.songId.isNotBlank() && meta.songId.all { it.isDigit() }) {
        mergeResult(fetchNetEaseDetailAndLyrics(meta.songId))
        if (bestCover.isNotBlank() && bestLyrics.isNotEmpty()) {
            return MusicVisualsData(coverUrl = bestCover, album = bestAlbum, lyrics = bestLyrics)
        }
    }

    if (query.isNotBlank()) {
        for (src in order) {
            if (bestLyrics.isNotEmpty() && bestCover.isNotBlank()) break
            when (src) {
                "kg" -> if (bestLyrics.isEmpty()) mergeResult(fetchKugouLyricsAndMeta(query))
                "qq" -> mergeResult(fetchQqLyricsAndMeta(query))
                "kw" -> mergeResult(fetchKuwoLyricsAndMeta(query))
                "mg" -> mergeResult(fetchMiguLyricsAndMeta(query))
                "wy" -> {
                    val encodedQ = URLEncoder.encode(query, "UTF-8")
                    httpGetUtf8("https://music.163.com/api/search/get?s=$encodedQ&type=1&limit=6", "https://music.163.com/")?.let { body ->
                        runCatching {
                            val songs = JSONObject(body).optJSONObject("result")?.optJSONArray("songs")
                            if (songs != null && songs.length() > 0) {
                                var chosenId = ""
                                val tLower = cleanTitle.lowercase()
                                val aLower = cleanArtist.lowercase()
                                for (i in 0 until songs.length()) {
                                    val sObj = songs.optJSONObject(i) ?: continue
                                    val sName = sObj.optString("name").lowercase()
                                    val artArr = sObj.optJSONArray("artists")
                                    val artStr = buildString {
                                        if (artArr != null) {
                                            for (j in 0 until artArr.length()) {
                                                append(artArr.optJSONObject(j)?.optString("name").orEmpty()).append(' ')
                                            }
                                        }
                                    }.lowercase()
                                    if (tLower.isNotBlank() && sName.contains(tLower) && (aLower.isBlank() || artStr.contains(aLower))) {
                                        chosenId = sObj.optLong("id", 0L).takeIf { it > 0L }?.toString().orEmpty()
                                        if (chosenId.isNotBlank()) break
                                    }
                                }
                                if (chosenId.isBlank()) {
                                    chosenId = songs.optJSONObject(0)?.optLong("id", 0L)?.takeIf { it > 0L }?.toString().orEmpty()
                                }
                                if (chosenId.isNotBlank()) {
                                    mergeResult(fetchNetEaseDetailAndLyrics(chosenId))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 3. Fallback to LRCLib public synced lyrics API if lyrics still empty
    if (bestLyrics.isEmpty() && cleanTitle.isNotBlank()) {
        val q = URLEncoder.encode(
            if (cleanArtist.isNotBlank()) "$cleanTitle $cleanArtist" else cleanTitle,
            "UTF-8"
        )
        httpGetUtf8("https://lrclib.net/api/search?q=$q")?.let { body ->
            runCatching {
                val arr = org.json.JSONArray(body)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val synced = item.optString("syncedLyrics")
                    if (synced.isNotBlank()) {
                        val parsed = parseLrcText(synced)
                        if (parsed.isNotEmpty()) {
                            bestLyrics = parsed
                            break
                        }
                    }
                }
            }
        }
    }

    return MusicVisualsData(coverUrl = bestCover, album = bestAlbum, lyrics = bestLyrics)
}

@OptIn(UnstableApi::class)
object MusicPlaybackManager {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(MusicPlaybackState())
    val state: StateFlow<MusicPlaybackState> = _state.asStateFlow()

    @Volatile
    private var appContext: Context? = null
    private var exoPlayer: ExoPlayer? = null
    private var resolveJob: Job? = null
    private var lyricJob: Job? = null
    private var tickerJob: Job? = null
    private var bufferingWatchdogJob: Job? = null
    private var coverBitmap: Bitmap? = null
    private var coverBitmapUrl: String = ""
    @Volatile
    private var forceAudioMode: Boolean = false
    @Volatile
    private var currentResolvedUrl: String = ""
    @Volatile
    private var currentResolvedHeaders: Map<String, String> = emptyMap()
    @Volatile
    private var currentRequestedQualityKey: String = ""
    @Volatile
    private var currentActualQualityKey: String = ""
    @Volatile
    private var hasReachedReadyThisAttempt: Boolean = false
    private val attemptedRouteNamesThisTrack = LinkedHashSet<String>()
    private val QUALITY_RANK_ORDER = listOf("master", "atmos_plus", "atmos", "hires", "flac", "320k", "128k")
    private val BUFFERING_FALLBACK_TIMEOUT_MS = 6_000L

    private fun cancelBufferingWatchdog() {
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
    }

    private fun startBufferingWatchdog(expectedIndex: Int, expectedRoute: String) {
        cancelBufferingWatchdog()
        bufferingWatchdogJob = scope.launch {
            delay(BUFFERING_FALLBACK_TIMEOUT_MS)
            val st = _state.value
            if (!st.active || st.currentIndex != expectedIndex) return@launch
            if ((st.session?.routeName ?: "") != expectedRoute) return@launch
            if (hasReachedReadyThisAttempt) return@launch
            val p = exoPlayer
            val ready = p != null && p.playbackState == Player.STATE_READY && (p.isPlaying || p.currentPosition > 0L)
            if (ready) return@launch
            if (!tryFallbackLowerQualityRoute("高音质加载超时")) {
                // Keep playing/buffering if no lower route remains
            }
        }
    }

    private fun tryFallbackLowerQualityRoute(reason: String): Boolean {
        val st = _state.value
        val session = st.session ?: return false
        val routes = session.routes.filter { it.episodes.isNotEmpty() }
        if (routes.size <= 1) return false

        val failedKeys = LinkedHashSet<String>(st.unavailableQualityKeys)
        val curRouteName = session.routeName.trim()
        if (curRouteName.isNotBlank()) attemptedRouteNamesThisTrack.add(curRouteName)
        listOf(
            extractRouteQualityKey(curRouteName),
            currentActualQualityKey,
            currentRequestedQualityKey
        ).forEach { k ->
            val nk = normalizeQualityKey(k ?: "")
            if (nk.isNotBlank()) failedKeys.add(nk)
        }

        val supported = st.trackSupportedQualityKeys
        val rankOf: (VodRoute) -> Int = { r ->
            val qk = extractRouteQualityKey(r.name) ?: ""
            val idx = QUALITY_RANK_ORDER.indexOf(qk)
            if (idx >= 0) idx else QUALITY_RANK_ORDER.size + 1
        }
        val curKeyForRank = normalizeQualityKey(
            currentActualQualityKey.ifBlank { currentRequestedQualityKey.ifBlank { extractRouteQualityKey(curRouteName).orEmpty() } }
        )
        val curRank = QUALITY_RANK_ORDER.indexOf(curKeyForRank)
        val candidates = routes.filter { r ->
            if (r.name == curRouteName) return@filter false
            if (attemptedRouteNamesThisTrack.contains(r.name)) return@filter false
            val qk = extractRouteQualityKey(r.name)
            if (qk != null && failedKeys.contains(qk)) return@filter false
            if (curRank >= 0 && qk != null) {
                val rRank = QUALITY_RANK_ORDER.indexOf(qk)
                if (rRank in 0..curRank) return@filter false
            }
            true
        }.sortedWith(
            compareBy<VodRoute>(
                { r ->
                    val qk = extractRouteQualityKey(r.name)
                    if (supported.isNotEmpty() && qk != null && supported.contains(qk)) 0 else 1
                },
                { r -> rankOf(r) }
            )
        )
        val nextRoute = candidates.firstOrNull() ?: return false
        attemptedRouteNamesThisTrack.add(nextRoute.name)
        cancelBufferingWatchdog()
        resolveJob?.cancel()
        runCatching { exoPlayer?.stop() }

        val curEpName = session.episodes.getOrNull(st.currentIndex)?.name?.trim().orEmpty()
        val matchedIdx = if (curEpName.isNotBlank()) {
            nextRoute.episodes.indexOfFirst { it.name.trim() == curEpName }
        } else -1
        val safeIdx = if (matchedIdx >= 0) matchedIdx else st.currentIndex.coerceIn(0, nextRoute.episodes.lastIndex)
        val nextQKey = extractRouteQualityKey(nextRoute.name).orEmpty()
        _state.update { cur ->
            cur.copy(
                session = session.copy(
                    routeName = nextRoute.name,
                    episodes = nextRoute.episodes,
                    currentIndex = safeIdx
                ),
                unavailableQualityKeys = failedKeys,
                qualityLabel = if (nextQKey.isNotBlank()) formatQualityKeyLabel(nextQKey) else nextRoute.name,
                actualQualityKey = nextQKey.ifBlank { cur.actualQualityKey },
                isResolving = true,
                errorMsg = null
            )
        }
        playIndex(safeIdx)
        return true
    }

    internal var onServiceUpdate: (() -> Unit)? = null

    @OptIn(UnstableApi::class)
    private fun syncRealAudioQualityFromPlayer(player: ExoPlayer) {
        val fmt: Format? = player.audioFormat ?: run {
            var found: Format? = null
            for (g in player.currentTracks.groups) {
                if (g.type == C.TRACK_TYPE_AUDIO && g.isSelected) {
                    for (i in 0 until g.length) {
                        if (g.isTrackSelected(i)) {
                            found = g.getTrackFormat(i)
                            break
                        }
                    }
                }
                if (found != null) break
            }
            found
        }
        val urlClean = currentResolvedUrl.lowercase().substringBefore('?').substringBefore('#')
        val urlExt = urlClean.substringAfterLast('.', "")
        val mime = (fmt?.sampleMimeType ?: "").lowercase()
        val sampleRate = fmt?.sampleRate ?: Format.NO_VALUE
        val rawBitrate = fmt?.bitrate ?: Format.NO_VALUE
        val avgBitrate = fmt?.averageBitrate ?: Format.NO_VALUE
        val bitrate = if (rawBitrate > 0) rawBitrate else avgBitrate
        val pcmEnc = fmt?.pcmEncoding ?: Format.NO_VALUE
        val bitDepth = when (pcmEnc) {
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
            else -> 0
        }

        val isLossless = mime.contains("flac") || mime.contains("alac") || mime.contains("wav") ||
            mime.contains("pcm") || urlExt == "flac" || urlExt == "wav" || urlExt == "ape"
        val isLossy = mime.contains("mpeg") || mime.contains("mp4a") || mime.contains("aac") ||
            mime.contains("opus") || mime.contains("vorbis") ||
            urlExt == "mp3" || urlExt == "m4a" || urlExt == "aac" || urlExt == "ogg" || urlExt == "opus"

        if (!isLossless && !isLossy) return

        val fallbackKey = currentActualQualityKey.ifBlank { currentRequestedQualityKey }
        val newLabel: String
        val detectedKey: String
        if (isLossless) {
            val isHiRes = sampleRate > 48_000 || bitDepth >= 24
            detectedKey = when {
                fallbackKey == "master" && isHiRes -> "master"
                isHiRes -> "hires"
                else -> "flac"
            }
            val baseTag = when (detectedKey) {
                "master" -> "母带"
                "hires" -> "Hi-Res"
                else -> "FLAC"
            }
            val srStr = when {
                sampleRate <= 0 -> ""
                sampleRate % 1000 == 0 -> "${sampleRate / 1000}kHz"
                else -> String.format("%.1fkHz", sampleRate / 1000.0)
            }
            val bdStr = if (bitDepth > 0) "${bitDepth}bit" else ""
            val specStr = listOf(srStr, bdStr).filter { it.isNotBlank() }.joinToString("/")
            newLabel = if (specStr.isNotBlank()) "$baseTag · $specStr" else baseTag
        } else {
            val codec = when {
                mime.contains("mpeg") || urlExt == "mp3" -> "MP3"
                mime.contains("mp4a") || mime.contains("aac") || urlExt == "m4a" || urlExt == "aac" -> "AAC"
                mime.contains("opus") || urlExt == "opus" -> "OPUS"
                mime.contains("vorbis") || urlExt == "ogg" -> "OGG"
                else -> "音频"
            }
            val kbps = if (bitrate > 0) {
                ((bitrate + 500) / 1000)
            } else {
                when (fallbackKey) {
                    "320k" -> 320
                    "128k" -> 128
                    else -> 0
                }
            }
            detectedKey = if (kbps >= 256) "320k" else "128k"
            newLabel = if (kbps > 0) "$codec ${kbps}K" else codec
        }

        currentActualQualityKey = detectedKey
        _state.update { st ->
            val extraUnavailable = LinkedHashSet<String>(st.unavailableQualityKeys)
            // If a lossless request actually decoded as lossy, mark higher tiers unavailable for this track
            if (isLossy && currentRequestedQualityKey in setOf("master", "atmos_plus", "atmos", "hires", "flac")) {
                extraUnavailable.add(currentRequestedQualityKey)
                if (currentRequestedQualityKey == "master") extraUnavailable.addAll(listOf("hires", "flac"))
                if (currentRequestedQualityKey == "hires") extraUnavailable.add("flac")
            }
            val syncedSession = st.session?.let { sess ->
                val matched = sess.routes.firstOrNull { extractRouteQualityKey(it.name) == detectedKey }
                if (matched != null && matched.name != sess.routeName) {
                    sess.copy(routeName = matched.name)
                } else sess
            }
            st.copy(
                session = syncedSession,
                qualityLabel = newLabel,
                actualQualityKey = detectedKey,
                unavailableQualityKeys = extraUnavailable
            )
        }
        onServiceUpdate?.invoke()
    }

    @OptIn(UnstableApi::class)
    private fun ensurePlayer(context: Context): ExoPlayer {
        val ctx = context.applicationContext
        appContext = ctx
        exoPlayer?.let { return it }
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val player = ExoPlayer.Builder(ctx)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
                onServiceUpdate?.invoke()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    hasReachedReadyThisAttempt = true
                    cancelBufferingWatchdog()
                    val dur = player.duration.coerceAtLeast(0L)
                    _state.update { it.copy(durationMs = dur, isResolving = false, errorMsg = null) }
                    syncRealAudioQualityFromPlayer(player)
                    onServiceUpdate?.invoke()
                } else if (playbackState == Player.STATE_BUFFERING && !hasReachedReadyThisAttempt) {
                    val st = _state.value
                    startBufferingWatchdog(st.currentIndex, st.session?.routeName.orEmpty())
                } else if (playbackState == Player.STATE_ENDED) {
                    cancelBufferingWatchdog()
                    handleTrackEnded()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                syncRealAudioQualityFromPlayer(player)
            }

            override fun onPlayerError(error: PlaybackException) {
                cancelBufferingWatchdog()
                if (tryFallbackLowerQualityRoute("播放失败: ${error.errorCodeName}")) {
                    return
                }
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isResolving = false,
                        errorMsg = "音频播放失败: ${error.errorCodeName}"
                    )
                }
                onServiceUpdate?.invoke()
            }
        })
        exoPlayer = player
        startProgressTicker()
        return player
    }

    private fun startProgressTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (true) {
                val p = exoPlayer
                if (p != null && _state.value.active) {
                    val pos = p.currentPosition.coerceAtLeast(0L)
                    val dur = p.duration.coerceAtLeast(0L)
                    if (pos != _state.value.positionMs || (dur > 0L && dur != _state.value.durationMs)) {
                        _state.update {
                            it.copy(
                                positionMs = pos,
                                durationMs = if (dur > 0L) dur else it.durationMs
                            )
                        }
                    }
                }
                delay(250L)
            }
        }
    }

    fun startSession(context: Context, session: PlayerSession, forceAudio: Boolean = false) {
        appContext = context.applicationContext
        forceAudioMode = forceAudio
        val idx = session.currentIndex.coerceIn(0, (session.episodes.size - 1).coerceAtLeast(0))
        _state.update {
            it.copy(
                active = true,
                session = session.copy(currentIndex = idx),
                currentIndex = idx,
                errorMsg = null,
                autoSwitchToVideoSession = null
            )
        }
        startForegroundService(context.applicationContext)
        playIndex(idx)
    }

    fun appendToQueue(context: Context, ep: VodEpisode, sourceKey: String = "", poster: String = ""): Boolean {
        val current = _state.value
        val existingSession = current.session
        if (current.active && existingSession != null) {
            val dup = existingSession.episodes.any { it.url == ep.url && ep.url.isNotBlank() }
            if (dup) return false
            val updated = existingSession.episodes + ep
            _state.update {
                it.copy(session = existingSession.copy(episodes = updated))
            }
            return true
        }
        startSession(
            context = context,
            session = PlayerSession(
                title = ep.name,
                isLive = false,
                sourceKey = sourceKey,
                routeName = "播放队列",
                episodes = listOf(ep),
                currentIndex = 0,
                directUrl = ep.url,
                poster = poster
            ),
            forceAudio = true
        )
        return true
    }

    fun clearAutoSwitchToVideo() {
        _state.update { it.copy(autoSwitchToVideoSession = null) }
    }

    fun playIndex(index: Int) {
        val ctx = appContext ?: return
        val session = _state.value.session ?: return
        val episodes = session.episodes
        val safeIdx = if (episodes.isNotEmpty()) index.coerceIn(0, episodes.lastIndex) else 0
        val ep = episodes.getOrNull(safeIdx)
        val rawUrl = ep?.url?.ifBlank { session.directUrl } ?: session.directUrl
        val rawTitle = ep?.name?.ifBlank { session.title } ?: session.title
        val meta = parseLxPlayMetadata(rawUrl, rawTitle, session.poster, session.routeName)

        val prevState = _state.value
        val sameTrack = prevState.active &&
            prevState.currentIndex == safeIdx &&
            prevState.session?.vodId == session.vodId &&
            prevState.trackTitle == meta.title
        cancelBufferingWatchdog()
        hasReachedReadyThisAttempt = false
        if (!sameTrack) {
            attemptedRouteNamesThisTrack.clear()
        }
        if (session.routeName.isNotBlank()) {
            attemptedRouteNamesThisTrack.add(session.routeName.trim())
        }
        currentResolvedUrl = ""
        currentRequestedQualityKey = meta.qualityKey
        currentActualQualityKey = meta.qualityKey

        _state.update {
            it.copy(
                active = true,
                session = session.copy(currentIndex = safeIdx, directUrl = rawUrl),
                currentIndex = safeIdx,
                trackTitle = meta.title,
                artist = meta.artist,
                album = meta.album,
                coverUrl = meta.coverUrl,
                qualityLabel = meta.quality,
                actualQualityKey = meta.qualityKey,
                unavailableQualityKeys = if (sameTrack) prevState.unavailableQualityKeys else emptySet(),
                trackSupportedQualityKeys = meta.supportedQualities,
                isResolving = true,
                positionMs = 0L,
                durationMs = 0L,
                lyrics = emptyList(),
                lyricsLoading = true,
                errorMsg = null
            )
        }
        onServiceUpdate?.invoke()
        loadCoverAsync(meta.coverUrl)
        if (meta.platform.equals("kw", ignoreCase = true) && meta.songId.isNotBlank()) {
            scope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    runCatching {
                        val conn = URL("http://artistpicserver.kuwo.cn/pic.web?corp=kuwo&type=rid_pic&pictype=500&size=500&rid=${URLEncoder.encode(meta.songId, "UTF-8")}").openConnection() as HttpURLConnection
                        conn.connectTimeout = 5000
                        conn.readTimeout = 5000
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                        if (conn.responseCode == 200) {
                            conn.inputStream.bufferedReader().use { it.readText() }.trim()
                        } else ""
                    }.getOrDefault("")
                }
                val clean = normalizeMusicCoverUrl(resolved)
                if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
                    if (_state.value.currentIndex == safeIdx) {
                        _state.update { it.copy(coverUrl = clean) }
                        loadCoverAsync(clean)
                    }
                }
            }
        }
        loadLyricsAsync(meta)

        resolveJob?.cancel()
        resolveJob = scope.launch {
            try {
                var playUrl = rawUrl.trim()
                val headers = LinkedHashMap<String, String>(session.headers)
                val needsResolve = playUrl.startsWith("lxplay://", ignoreCase = true) ||
                    (!playUrl.startsWith("http://", ignoreCase = true) && !playUrl.startsWith("https://", ignoreCase = true)) ||
                    session.sourceKey.isNotBlank()

                if (needsResolve && session.sourceKey.isNotBlank()) {
                    val res = withContext(Dispatchers.IO) {
                        SolisNative.call("resolve_play", JSONObject().apply {
                            put("sourceKey", session.sourceKey)
                            put("vodId", session.vodId)
                            put("flag", session.routeName)
                            put("url", rawUrl)
                        })
                    }
                    val obj = when (res) {
                        is JSONObject -> res
                        is String -> runCatching { JSONObject(res) }.getOrNull()
                        else -> null
                    }
                    val resolved = obj?.optString("url").orEmpty().trim()
                    if (resolved.isNotBlank()) {
                        playUrl = resolved
                    }
                    val hdrObj = obj?.optJSONObject("headers") ?: obj?.optJSONObject("header")
                    if (hdrObj != null) {
                        val keys = hdrObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = hdrObj.optString(k)
                            if (v.isNotBlank()) headers[k] = v
                        }
                    }
                }

                var resolvedActualQ = ""
                var resolvedFailedRaw = ""
                val headerIter = headers.entries.iterator()
                while (headerIter.hasNext()) {
                    val entry = headerIter.next()
                    when (entry.key.lowercase()) {
                        "x-solis-actual-quality" -> {
                            resolvedActualQ = entry.value.trim()
                            headerIter.remove()
                        }
                        "x-solis-requested-quality" -> {
                            headerIter.remove()
                        }
                        "x-solis-failed-qualities" -> {
                            resolvedFailedRaw = entry.value.trim()
                            headerIter.remove()
                        }
                    }
                }
                if (resolvedActualQ.isNotBlank() || resolvedFailedRaw.isNotBlank()) {
                    val normActual = normalizeQualityKey(resolvedActualQ)
                    val failedSet = resolvedFailedRaw.split(",")
                        .map { normalizeQualityKey(it) }
                        .filter { it.isNotBlank() && it != normActual }
                        .toSet()
                    if (normActual.isNotBlank()) {
                        currentActualQualityKey = normActual
                    }
                    _state.update { st ->
                        val nextSession = if (normActual.isNotBlank() && st.session != null) {
                            val matched = st.session.routes.firstOrNull { extractRouteQualityKey(it.name) == normActual }
                            if (matched != null && matched.name != st.session.routeName) {
                                st.session.copy(routeName = matched.name)
                            } else st.session
                        } else st.session
                        st.copy(
                            session = nextSession,
                            qualityLabel = if (normActual.isNotBlank()) formatQualityKeyLabel(normActual) else st.qualityLabel,
                            actualQualityKey = normActual.ifBlank { st.actualQualityKey },
                            unavailableQualityKeys = st.unavailableQualityKeys + failedSet
                        )
                    }
                }
                currentResolvedUrl = playUrl
                currentResolvedHeaders = headers.toMap()

                if (!playUrl.startsWith("http://", ignoreCase = true) && !playUrl.startsWith("https://", ignoreCase = true)) {
                    val isLxSource = rawUrl.trim().startsWith("lxplay://", ignoreCase = true)
                    if (!isLxSource && tryFallbackLowerQualityRoute("解析返回无效地址")) {
                        return@launch
                    }
                    _state.update { it.copy(isResolving = false, errorMsg = "未能解析到有效的音频播放地址") }
                    onServiceUpdate?.invoke()
                    return@launch
                }

                // Auto-switch to video mode if resolved stream is actually video (unless user manually forced audio)
                if (!forceAudioMode && isLikelyVideoUrl(playUrl)) {
                    val videoSession = session.copy(
                        currentIndex = safeIdx,
                        directUrl = playUrl,
                        headers = headers
                    )
                    exoPlayer?.stop()
                    exoPlayer?.clearMediaItems()
                    _state.update {
                        it.copy(
                            active = false,
                            isPlaying = false,
                            isResolving = false,
                            autoSwitchToVideoSession = videoSession
                        )
                    }
                    appContext?.let { c ->
                        runCatching { c.stopService(Intent(c, MusicPlaybackService::class.java)) }
                    }
                    return@launch
                }

                val player = ensurePlayer(ctx)
                val ua = headers["User-Agent"] ?: headers["user-agent"]
                    ?: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent(ua)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(15_000)
                    .setReadTimeoutMs(15_000)
                if (headers.isNotEmpty()) {
                    httpFactory.setDefaultRequestProperties(headers)
                }
                val mediaSource = DefaultMediaSourceFactory(httpFactory)
                    .createMediaSource(MediaItem.fromUri(playUrl))

                player.stop()
                player.setMediaSource(mediaSource)
                player.prepare()
                player.playWhenReady = true
                startBufferingWatchdog(safeIdx, _state.value.session?.routeName ?: session.routeName)
                onServiceUpdate?.invoke()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val isLxSource = rawUrl.trim().startsWith("lxplay://", ignoreCase = true)
                if (!isLxSource && tryFallbackLowerQualityRoute(t.message ?: "音频解析失败")) {
                    return@launch
                }
                _state.update {
                    it.copy(
                        isResolving = false,
                        isPlaying = false,
                        errorMsg = t.message ?: "音频解析失败"
                    )
                }
                onServiceUpdate?.invoke()
            }
        }
    }

    private fun loadLyricsAsync(meta: ParsedLxMeta) {
        lyricJob?.cancel()
        val targetIndex = _state.value.currentIndex
        val targetTitle = meta.title
        lyricJob = scope.launch {
            val visuals = withContext(Dispatchers.IO) { fetchMusicVisualsSync(meta) }
            if (_state.value.currentIndex != targetIndex || _state.value.trackTitle != targetTitle) return@launch
            _state.update { st ->
                st.copy(
                    lyrics = visuals.lyrics,
                    lyricsLoading = false,
                    coverUrl = if (visuals.coverUrl.isNotBlank()) visuals.coverUrl else st.coverUrl,
                    album = if (st.album.isBlank() && visuals.album.isNotBlank()) visuals.album else st.album
                )
            }
            if (visuals.coverUrl.isNotBlank()) {
                loadCoverAsync(visuals.coverUrl)
            }
        }
    }

    private fun loadCoverAsync(url: String) {
        if (url.isBlank() || url == coverBitmapUrl) return
        scope.launch(Dispatchers.IO) {
            val bmp = runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            if (bmp != null) {
                coverBitmapUrl = url
                coverBitmap = bmp
                mainHandler.post { onServiceUpdate?.invoke() }
            }
        }
    }

    internal fun currentCoverBitmap(): Bitmap? = coverBitmap

    fun togglePlayPause() {
        val p = exoPlayer ?: return
        if (p.isPlaying) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_ENDED) {
                p.seekTo(0L)
            }
            p.play()
        }
    }

    fun seekTo(posMs: Long) {
        val p = exoPlayer ?: return
        val clamped = posMs.coerceIn(0L, p.duration.coerceAtLeast(0L))
        p.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
        onServiceUpdate?.invoke()
    }

    fun skipNext() {
        val st = _state.value
        val count = st.session?.episodes?.size ?: 0
        if (count <= 1) {
            seekTo(0L)
            return
        }
        val nextIdx = when (st.playMode) {
            MusicPlayMode.SHUFFLE -> {
                var candidate = Random.nextInt(count)
                if (candidate == st.currentIndex) candidate = (st.currentIndex + 1) % count
                candidate
            }
            else -> (st.currentIndex + 1) % count
        }
        playIndex(nextIdx)
    }

    fun skipPrevious() {
        val st = _state.value
        val count = st.session?.episodes?.size ?: 0
        if (count <= 1 || st.positionMs > 5_000L) {
            seekTo(0L)
            return
        }
        val prevIdx = if (st.currentIndex > 0) st.currentIndex - 1 else count - 1
        playIndex(prevIdx)
    }

    fun cyclePlayMode() {
        _state.update {
            val next = when (it.playMode) {
                MusicPlayMode.SEQUENCE -> MusicPlayMode.REPEAT_ONE
                MusicPlayMode.REPEAT_ONE -> MusicPlayMode.SHUFFLE
                MusicPlayMode.SHUFFLE -> MusicPlayMode.SEQUENCE
            }
            it.copy(playMode = next)
        }
    }

    fun switchRoute(route: VodRoute) {
        val st = _state.value
        val session = st.session ?: return
        if (route.episodes.isEmpty()) return
        val safeIdx = st.currentIndex.coerceIn(0, route.episodes.lastIndex)
        _state.update {
            it.copy(
                session = session.copy(
                    routeName = route.name,
                    episodes = route.episodes,
                    currentIndex = safeIdx
                )
            )
        }
        playIndex(safeIdx)
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.map { ch ->
            when {
                ch in "<>:\"/\\|?*" -> '_'
                ch.code < 32 -> ' '
                else -> ch
            }
        }.joinToString("")
        val compact = cleaned.trim().replace(Regex("\\s+"), " ").trim('.', ' ', '_')
        return if (compact.isBlank()) "SolisReel_Track" else compact.take(100)
    }

    private fun detectAudioMimeAndExt(url: String, contentType: String, quality: String): Pair<String, String> {
        val ct = contentType.lowercase()
        when {
            ct.contains("flac") -> return "audio/flac" to "flac"
            ct.contains("mpeg") || ct.contains("mp3") -> return "audio/mpeg" to "mp3"
            ct.contains("mp4") || ct.contains("aac") || ct.contains("m4a") -> return "audio/mp4" to "m4a"
            ct.contains("wav") -> return "audio/wav" to "wav"
            ct.contains("ogg") || ct.contains("opus") -> return "audio/ogg" to "ogg"
        }
        val clean = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            clean.endsWith(".flac") -> "audio/flac" to "flac"
            clean.endsWith(".mp3") -> "audio/mpeg" to "mp3"
            clean.endsWith(".m4a") || clean.endsWith(".aac") -> "audio/mp4" to "m4a"
            clean.endsWith(".wav") -> "audio/wav" to "wav"
            clean.endsWith(".ogg") || clean.endsWith(".opus") -> "audio/ogg" to "ogg"
            quality.lowercase().let {
                it.contains("flac") || it.contains("母带") || it.contains("master") || it.contains("hi-res") || it.contains("hires") || it.contains("无损")
            } -> "audio/flac" to "flac"
            else -> "audio/mpeg" to "mp3"
        }
    }

    fun downloadTrack(
        context: Context,
        rawUrl: String,
        title: String,
        artist: String = "",
        sourceKey: String = "",
        vodId: String = "",
        routeName: String = "",
        qualityHint: String = ""
    ) {
        val appCtx = context.applicationContext
        val trackKey = rawUrl.trim().ifBlank { "$title|$artist" }
        if (_state.value.downloadingTrackUrls.contains(trackKey)) {
            mainHandler.post {
                Toast.makeText(appCtx, "该歌曲正在下载中…", Toast.LENGTH_SHORT).show()
            }
            return
        }
        _state.update { it.copy(downloadingTrackUrls = it.downloadingTrackUrls + trackKey) }
        mainHandler.post {
            Toast.makeText(appCtx, "正在下载：${title.ifBlank { "歌曲" }}…", Toast.LENGTH_SHORT).show()
        }

        scope.launch(Dispatchers.IO) {
            try {
                var playUrl = rawUrl.trim()
                val headers = LinkedHashMap<String, String>()
                var actualQuality = qualityHint.trim()

                val curState = _state.value
                val samePlaying = curState.active &&
                    curState.session?.directUrl?.trim() == playUrl &&
                    (currentResolvedUrl.startsWith("http://", ignoreCase = true) ||
                        currentResolvedUrl.startsWith("https://", ignoreCase = true))

                if (samePlaying) {
                    playUrl = currentResolvedUrl
                    headers.putAll(currentResolvedHeaders)
                    if (actualQuality.isBlank()) {
                        actualQuality = curState.qualityLabel.ifBlank { formatQualityKeyLabel(curState.actualQualityKey) }
                    }
                } else {
                    val needsResolve = playUrl.startsWith("lxplay://", ignoreCase = true) ||
                        (!playUrl.startsWith("http://", ignoreCase = true) && !playUrl.startsWith("https://", ignoreCase = true))
                    if (needsResolve && sourceKey.isNotBlank()) {
                        val res = SolisNative.call("resolve_play", JSONObject().apply {
                            put("sourceKey", sourceKey)
                            put("vodId", vodId)
                            put("flag", routeName)
                            put("url", playUrl)
                        })
                        val obj = when (res) {
                            is JSONObject -> res
                            is String -> runCatching { JSONObject(res) }.getOrNull()
                            else -> null
                        }
                        val resolved = obj?.optString("url").orEmpty().trim()
                        if (resolved.isNotBlank()) playUrl = resolved
                        val hdrObj = obj?.optJSONObject("headers") ?: obj?.optJSONObject("header")
                        if (hdrObj != null) {
                            val keys = hdrObj.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val v = hdrObj.optString(k)
                                if (k.equals("x-solis-actual-quality", ignoreCase = true)) {
                                    if (v.isNotBlank()) actualQuality = formatQualityKeyLabel(v)
                                } else if (
                                    !k.equals("x-solis-requested-quality", ignoreCase = true) &&
                                    !k.equals("x-solis-failed-qualities", ignoreCase = true) &&
                                    v.isNotBlank()
                                ) {
                                    headers[k] = v
                                }
                            }
                        }
                    }
                }

                if (!playUrl.startsWith("http://", ignoreCase = true) && !playUrl.startsWith("https://", ignoreCase = true)) {
                    throw IllegalStateException("未能解析到可下载的音频直链")
                }

                val conn = (URL(playUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    requestMethod = "GET"
                    var hasUa = false
                    headers.forEach { (k, v) ->
                        if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                        setRequestProperty(k, v)
                    }
                    if (!hasUa) {
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    }
                }

                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    throw IllegalStateException("音频下载失败（HTTP $code）")
                }
                val contentType = conn.contentType.orEmpty()
                val ctLower = contentType.lowercase()
                if (ctLower.contains("text/html") || ctLower.contains("application/json")) {
                    conn.disconnect()
                    throw IllegalStateException("音源返回了无效的音频内容")
                }

                val (mimeType, ext) = detectAudioMimeAndExt(playUrl, contentType, actualQuality)
                val cleanTitle = title.replace(Regex("^\\d+\\.\\s*"), "").trim()
                val cleanArtist = artist.trim()
                val baseName = when {
                    cleanArtist.isNotBlank() && cleanTitle.isNotBlank() && !cleanTitle.contains(cleanArtist) -> "$cleanArtist - $cleanTitle"
                    cleanTitle.isNotBlank() -> cleanTitle
                    else -> "SolisReel_Track"
                }
                val qTag = if (actualQuality.isNotBlank()) " [${sanitizeFileName(actualQuality)}]" else ""
                val displayName = "${sanitizeFileName(baseName + qTag)}.$ext"

                var totalBytes = 0L
                val savedLocation: String
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = appCtx.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/SolisReel")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("无法创建媒体库音频文件")
                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            conn.inputStream.use { inp ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val n = inp.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    totalBytes += n
                                }
                            }
                            out.flush()
                        } ?: throw IllegalStateException("无法写入音频文件")
                        if (totalBytes < 4096L) {
                            resolver.delete(uri, null, null)
                            throw IllegalStateException("下载的文件过小，可能不是有效音频")
                        }
                        val doneValues = ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }
                        resolver.update(uri, doneValues, null, null)
                    } catch (e: Throwable) {
                        runCatching { resolver.delete(uri, null, null) }
                        throw e
                    }
                    savedLocation = "音乐/SolisReel/$displayName"
                } else {
                    val dir = File(appCtx.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "SolisReel")
                    if (!dir.exists()) dir.mkdirs()
                    val outFile = File(dir, displayName)
                    val tmpFile = File(dir, ".$displayName.part")
                    try {
                        FileOutputStream(tmpFile).use { out ->
                            conn.inputStream.use { inp ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val n = inp.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    totalBytes += n
                                }
                            }
                            out.flush()
                        }
                        if (totalBytes < 4096L) {
                            tmpFile.delete()
                            throw IllegalStateException("下载的文件过小，可能不是有效音频")
                        }
                        if (outFile.exists()) outFile.delete()
                        tmpFile.renameTo(outFile)
                    } catch (e: Throwable) {
                        tmpFile.delete()
                        throw e
                    }
                    savedLocation = outFile.absolutePath
                }
                conn.disconnect()

                val mbStr = String.format("%.1f MB", totalBytes / (1024.0 * 1024.0))
                mainHandler.post {
                    Toast.makeText(appCtx, "已下载到 $savedLocation（$mbStr）", Toast.LENGTH_LONG).show()
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    Toast.makeText(appCtx, "下载失败：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
                }
            } finally {
                _state.update { it.copy(downloadingTrackUrls = it.downloadingTrackUrls - trackKey) }
            }
        }
    }

    fun retryCurrent() {
        playIndex(_state.value.currentIndex)
    }

    private fun handleTrackEnded() {
        val st = _state.value
        if (st.playMode == MusicPlayMode.REPEAT_ONE) {
            seekTo(0L)
            exoPlayer?.play()
        } else {
            skipNext()
        }
    }

    fun stopAndDismiss() {
        cancelBufferingWatchdog()
        attemptedRouteNamesThisTrack.clear()
        resolveJob?.cancel()
        lyricJob?.cancel()
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        _state.value = MusicPlaybackState()
        appContext?.let { ctx ->
            runCatching { ctx.stopService(Intent(ctx, MusicPlaybackService::class.java)) }
        }
    }

    private fun startForegroundService(context: Context) {
        val intent = Intent(context, MusicPlaybackService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}

class MusicPlaybackService : Service() {

    companion object {
        private const val CHANNEL_ID = "solisreel_music_playback"
        private const val NOTIFICATION_ID = 4108
        const val ACTION_PLAY_PAUSE = "com.solisreel.android.music.PLAY_PAUSE"
        const val ACTION_NEXT = "com.solisreel.android.music.NEXT"
        const val ACTION_PREV = "com.solisreel.android.music.PREV"
        const val ACTION_STOP = "com.solisreel.android.music.STOP"
    }

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        mediaSession = MediaSession(this, "SolisReelMusicSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = MusicPlaybackManager.togglePlayPause()
                override fun onPause() = MusicPlaybackManager.togglePlayPause()
                override fun onSkipToNext() = MusicPlaybackManager.skipNext()
                override fun onSkipToPrevious() = MusicPlaybackManager.skipPrevious()
                override fun onSeekTo(pos: Long) = MusicPlaybackManager.seekTo(pos)
                override fun onStop() = MusicPlaybackManager.stopAndDismiss()
            })
            isActive = true
        }
        MusicPlaybackManager.onServiceUpdate = { updateSessionAndNotification() }
        startForegroundCompat(buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> MusicPlaybackManager.togglePlayPause()
            ACTION_NEXT -> MusicPlaybackManager.skipNext()
            ACTION_PREV -> MusicPlaybackManager.skipPrevious()
            ACTION_STOP -> {
                MusicPlaybackManager.stopAndDismiss()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        updateSessionAndNotification()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        MusicPlaybackManager.stopAndDismiss()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        MusicPlaybackManager.onServiceUpdate = null
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "曜影音乐播放",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "后台音频播放与锁屏媒体控制"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateSessionAndNotification() {
        val st = MusicPlaybackManager.state.value
        if (!st.active) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP
        val pbState = PlaybackState.Builder()
            .setActions(actions)
            .setState(
                if (st.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                st.positionMs,
                if (st.isPlaying) 1f else 0f
            )
            .build()
        mediaSession?.setPlaybackState(pbState)

        val metaBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, st.trackTitle.ifBlank { "曜影音乐" })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, st.artist.ifBlank { st.qualityLabel })
            .putString(MediaMetadata.METADATA_KEY_ALBUM, st.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, st.durationMs)
        MusicPlaybackManager.currentCoverBitmap()?.let {
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it)
        }
        mediaSession?.setMetadata(metaBuilder.build())

        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun servicePendingIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, MusicPlaybackService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(this, reqCode, intent, flags)
    }

    private fun buildNotification(): Notification {
        val st = MusicPlaybackManager.state.value
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        builder.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(st.trackTitle.ifBlank { "曜影音乐" })
            .setContentText(
                listOf(st.artist, st.qualityLabel).filter { it.isNotBlank() }.joinToString(" · ")
                    .ifBlank { "正在播放" }
            )
            .setContentIntent(contentPi)
            .setOngoing(st.isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        MusicPlaybackManager.currentCoverBitmap()?.let { builder.setLargeIcon(it) }

        val prevAction = Notification.Action.Builder(
            android.R.drawable.ic_media_previous,
            "上一曲",
            servicePendingIntent(ACTION_PREV, 1)
        ).build()
        val playPauseAction = Notification.Action.Builder(
            if (st.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (st.isPlaying) "暂停" else "播放",
            servicePendingIntent(ACTION_PLAY_PAUSE, 2)
        ).build()
        val nextAction = Notification.Action.Builder(
            android.R.drawable.ic_media_next,
            "下一曲",
            servicePendingIntent(ACTION_NEXT, 3)
        ).build()

        builder.addAction(prevAction)
        builder.addAction(playPauseAction)
        builder.addAction(nextAction)

        val mediaStyle = Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
        mediaSession?.sessionToken?.let { mediaStyle.setMediaSession(it) }
        builder.setStyle(mediaStyle)

        return builder.build()
    }
}
