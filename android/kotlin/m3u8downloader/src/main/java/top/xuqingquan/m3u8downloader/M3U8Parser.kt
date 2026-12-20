package top.xuqingquan.m3u8downloader

/**
 * HLS playlist parser (RFC 8216). Pure Kotlin/JVM — no Android Uri.
 */
object M3U8Parser {

    @JvmStatic
    fun parse(content: String, playlistUrl: String): Playlist {
        val text = content.removePrefix("\uFEFF")
        val lines = text.split('\n').map { it.trimEnd('\r').trim() }
        if (lines.none { it.startsWith("#EXTM3U") }) {
            throw PlaylistException("Not an M3U8 playlist: missing #EXTM3U")
        }
        val isMaster = lines.any { it.startsWith("#EXT-X-STREAM-INF") }
        val isMedia = lines.any { it.startsWith("#EXTINF") }
        return when {
            isMaster && !isMedia -> parseMaster(lines, playlistUrl)
            isMedia -> parseMedia(lines, playlistUrl)
            isMaster -> parseMaster(lines, playlistUrl)
            else -> throw PlaylistException("Playlist contains neither variants nor media segments")
        }
    }

    @JvmStatic
    fun isMasterPlaylist(content: String): Boolean {
        return content.lineSequence().any { it.trim().startsWith("#EXT-X-STREAM-INF") }
    }

    @JvmStatic
    fun isM3u8Url(url: String): Boolean = UrlResolver.isM3u8Url(url)

    internal fun parseMaster(lines: List<String>, playlistUrl: String): MasterPlaylist {
        val variants = mutableListOf<Variant>()
        var pending: Map<String, String>? = null
        for (line in lines) {
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                pending = parseAttributes(line.substringAfter(':', missingDelimiterValue = ""))
                continue
            }
            if (line.startsWith("#")) continue
            val attrs = pending ?: continue
            pending = null
            val bandwidth = attrs["BANDWIDTH"]?.toLongOrNull()
                ?: attrs["AVERAGE-BANDWIDTH"]?.toLongOrNull()
                ?: 0L
            variants.add(
                Variant(
                    bandwidth = bandwidth,
                    uri = line,
                    resolvedUri = UrlResolver.resolve(playlistUrl, line),
                    attributes = attrs
                )
            )
        }
        if (variants.isEmpty()) {
            throw PlaylistException("Master playlist has no variants")
        }
        return MasterPlaylist(playlistUrl, variants)
    }

    internal fun parseMedia(lines: List<String>, playlistUrl: String): MediaPlaylist {
        var mediaSequence = 0L
        var version: Int? = null
        var targetDuration: Double? = null
        var endList = false
        var currentKey: EncryptionKey? = null
        var currentMap: MapSegment? = null
        var pendingDuration: Double? = null
        var pendingByteRange: ByteRange? = null
        val lastRangeEndByUri = mutableMapOf<String, Long>()
        val segments = mutableListOf<MediaSegment>()
        var firstMap: MapSegment? = null

        for (line in lines) {
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-VERSION:") -> {
                    version = line.substringAfter(':').trim().toIntOrNull()
                }
                line.startsWith("#EXT-X-TARGETDURATION:") -> {
                    targetDuration = line.substringAfter(':').trim().toDoubleOrNull()
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull()
                        ?: throw PlaylistException("Invalid EXT-X-MEDIA-SEQUENCE")
                }
                line.startsWith("#EXT-X-ENDLIST") -> {
                    endList = true
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    currentKey = parseKey(line.substringAfter(':'), playlistUrl)
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    currentMap = parseMap(
                        line.substringAfter(':'),
                        playlistUrl,
                        currentKey,
                        mediaSequence
                    )
                    if (firstMap == null) {
                        firstMap = currentMap
                    }
                }
                line.startsWith("#EXTINF:") -> {
                    val raw = line.substringAfter(':')
                    val durationText = raw.substringBefore(',').trim()
                    pendingDuration = durationText.toDoubleOrNull()
                        ?: throw PlaylistException("Invalid EXTINF duration: $durationText")
                }
                line.startsWith("#EXT-X-BYTERANGE:") -> {
                    pendingByteRange = parseByteRangeSpec(line.substringAfter(':').trim())
                }
                line.startsWith("#") -> {
                    // Ignore other tags.
                }
                else -> {
                    val duration = pendingDuration
                        ?: throw PlaylistException("Segment URI without EXTINF: $line")
                    val sequence = mediaSequence + segments.size
                    val resolved = UrlResolver.resolve(playlistUrl, line)
                    val byteRange = pendingByteRange?.let { spec ->
                        val offset = if (spec.offset >= 0) {
                            spec.offset
                        } else {
                            lastRangeEndByUri[resolved]
                                ?: throw PlaylistException(
                                    "EXT-X-BYTERANGE without offset must follow a previous sub-range of the same URI"
                                )
                        }
                        ByteRange(spec.length, offset)
                    }
                    if (byteRange != null) {
                        lastRangeEndByUri[resolved] = byteRange.offset + byteRange.length
                    }
                    val key = currentKey
                    val iv = segmentIv(key, sequence)
                    segments.add(
                        MediaSegment(
                            index = segments.size,
                            uri = line,
                            resolvedUri = resolved,
                            duration = duration,
                            mediaSequence = sequence,
                            byteRange = byteRange,
                            key = key,
                            iv = iv,
                            map = currentMap
                        )
                    )
                    pendingDuration = null
                    pendingByteRange = null
                }
            }
        }

        if (pendingDuration != null) {
            throw PlaylistException("Playlist ended with EXTINF but no segment URI")
        }
        if (segments.isEmpty()) {
            throw PlaylistException("Media playlist has no segments")
        }
        return MediaPlaylist(
            sourceUrl = playlistUrl,
            mediaSequence = mediaSequence,
            endList = endList,
            segments = segments,
            map = firstMap,
            version = version,
            targetDuration = targetDuration
        )
    }

    internal fun parseKey(attributeText: String, playlistUrl: String): EncryptionKey {
        val attrs = parseAttributes(attributeText)
        val method = attrs["METHOD"]?.toUpperCase()
            ?: throw PlaylistException("EXT-X-KEY missing METHOD")
        if (method == "SAMPLE-AES" || method.startsWith("SAMPLE-AES")) {
            throw PlaylistException("Unsupported encryption METHOD=$method")
        }
        val keyFormat = attrs["KEYFORMAT"]
        if (keyFormat != null && !keyFormat.equals("identity", ignoreCase = true)) {
            throw PlaylistException("Unsupported EXT-X-KEY KEYFORMAT=$keyFormat")
        }
        return when (method) {
            "NONE" -> EncryptionKey(method = "NONE")
            "AES-128" -> {
                val uri = attrs["URI"]
                    ?: throw PlaylistException("EXT-X-KEY METHOD=AES-128 missing URI")
                val iv = attrs["IV"]?.let { Aes128Decryptor.parseIv(it) }
                EncryptionKey(
                    method = "AES-128",
                    uri = UrlResolver.resolve(playlistUrl, uri),
                    iv = iv
                )
            }
            else -> throw PlaylistException("Unsupported encryption METHOD=$method")
        }
    }

    internal fun parseMap(
        attributeText: String,
        playlistUrl: String,
        currentKey: EncryptionKey?,
        mediaSequence: Long
    ): MapSegment {
        val attrs = parseAttributes(attributeText)
        val uri = attrs["URI"] ?: throw PlaylistException("EXT-X-MAP missing URI")
        val resolved = UrlResolver.resolve(playlistUrl, uri)
        val byteRange = attrs["BYTERANGE"]?.let { spec ->
            val parsed = parseByteRangeSpec(spec)
            if (parsed.offset < 0) {
                throw PlaylistException("EXT-X-MAP BYTERANGE requires an explicit offset")
            }
            parsed
        }
        val key = currentKey?.takeUnless { it.isNone }
        return MapSegment(
            uri = uri,
            resolvedUri = resolved,
            byteRange = byteRange,
            key = key,
            iv = segmentIv(key, mediaSequence)
        )
    }

    /**
     * Parse `<n>[@<o>]`. Offset is -1 when omitted so the caller can fill it in.
     */
    internal fun parseByteRangeSpec(spec: String): ByteRange {
        val cleaned = spec.trim().removeSurrounding("\"")
        val at = cleaned.indexOf('@')
        return if (at >= 0) {
            val length = cleaned.substring(0, at).toLongOrNull()
                ?: throw PlaylistException("Invalid BYTERANGE length: $spec")
            val offset = cleaned.substring(at + 1).toLongOrNull()
                ?: throw PlaylistException("Invalid BYTERANGE offset: $spec")
            ByteRange(length, offset)
        } else {
            val length = cleaned.toLongOrNull()
                ?: throw PlaylistException("Invalid BYTERANGE: $spec")
            ByteRange(length, -1)
        }
    }

    fun parseAttributes(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val input = text.trim()
        var i = 0
        while (i < input.length) {
            while (i < input.length && (input[i] == ',' || input[i].isWhitespace())) i++
            if (i >= input.length) break
            val eq = input.indexOf('=', i)
            if (eq < 0) break
            val key = input.substring(i, eq).trim()
            i = eq + 1
            val value: String
            if (i < input.length && input[i] == '"') {
                i++
                val start = i
                while (i < input.length && input[i] != '"') i++
                value = input.substring(start, i)
                if (i < input.length && input[i] == '"') i++
            } else {
                val start = i
                while (i < input.length && input[i] != ',') i++
                value = input.substring(start, i).trim()
            }
            result[key] = value
        }
        return result
    }

    private fun segmentIv(key: EncryptionKey?, sequence: Long): ByteArray? {
        return when {
            key == null || key.isNone -> null
            key.iv != null -> key.iv
            key.isAes128 -> Aes128Decryptor.ivFromMediaSequence(sequence)
            else -> null
        }
    }
}
