package top.xuqingquan.m3u8downloader

class PlaylistException(message: String) : RuntimeException(message)

class DownloadException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

data class ByteRange(
    val length: Long,
    val offset: Long
) {
    fun rangeHeader(): String = "bytes=$offset-${offset + length - 1}"
}

class EncryptionKey(
    val method: String,
    val uri: String? = null,
    val iv: ByteArray? = null
) {
    val isNone: Boolean get() = method.equals("NONE", ignoreCase = true)
    val isAes128: Boolean get() = method.equals("AES-128", ignoreCase = true)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptionKey) return false
        if (method != other.method) return false
        if (uri != other.uri) return false
        return when {
            iv == null && other.iv == null -> true
            iv == null || other.iv == null -> false
            else -> iv.contentEquals(other.iv)
        }
    }

    override fun hashCode(): Int {
        var result = method.hashCode()
        result = 31 * result + (uri?.hashCode() ?: 0)
        result = 31 * result + (iv?.contentHashCode() ?: 0)
        return result
    }
}

class MapSegment(
    val uri: String,
    val resolvedUri: String,
    val byteRange: ByteRange? = null,
    val key: EncryptionKey? = null,
    val iv: ByteArray? = null
)

class MediaSegment(
    val index: Int,
    val uri: String,
    val resolvedUri: String,
    val duration: Double,
    val mediaSequence: Long,
    val byteRange: ByteRange? = null,
    val key: EncryptionKey? = null,
    val iv: ByteArray? = null,
    val map: MapSegment? = null
)

data class Variant(
    val bandwidth: Long,
    val uri: String,
    val resolvedUri: String,
    val attributes: Map<String, String> = emptyMap()
)

sealed class Playlist {
    abstract val sourceUrl: String
}

data class MasterPlaylist(
    override val sourceUrl: String,
    val variants: List<Variant>
) : Playlist() {
    fun selectHighestBandwidth(): Variant {
        if (variants.isEmpty()) {
            throw PlaylistException("Master playlist has no EXT-X-STREAM-INF variants")
        }
        var best = variants[0]
        for (i in 1 until variants.size) {
            if (variants[i].bandwidth > best.bandwidth) {
                best = variants[i]
            }
        }
        return best
    }
}

data class MediaPlaylist(
    override val sourceUrl: String,
    val mediaSequence: Long,
    val endList: Boolean,
    val segments: List<MediaSegment>,
    val map: MapSegment? = null,
    val version: Int? = null,
    val targetDuration: Double? = null
) : Playlist() {
    val isVod: Boolean get() = endList
    val isFmp4: Boolean
        get() = map != null || segments.any { segment ->
            val path = segment.uri.substringBefore('?').toLowerCase()
            path.endsWith(".m4s") || path.endsWith(".mp4") || path.endsWith(".m4a") || path.endsWith(".cmfv")
        }
}
