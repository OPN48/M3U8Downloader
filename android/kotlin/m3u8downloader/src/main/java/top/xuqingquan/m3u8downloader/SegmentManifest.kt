package top.xuqingquan.m3u8downloader

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class DownloadItem(
    val type: String,
    val url: String,
    val fileName: String,
    val mediaSequence: Long,
    val method: String,
    val keyUri: String?,
    val ivHex: String?,
    val byteRangeOffset: Long?,
    val byteRangeLength: Long?
)

internal data class SegmentManifest(
    val mediaSequence: Long,
    val endList: Boolean,
    val fmp4: Boolean,
    val items: List<DownloadItem>
) {
    fun toJson(): String {
        val root = JSONObject()
        root.put("mediaSequence", mediaSequence)
        root.put("endList", endList)
        root.put("fmp4", fmp4)
        val array = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("type", item.type)
            obj.put("url", item.url)
            obj.put("fileName", item.fileName)
            obj.put("mediaSequence", item.mediaSequence)
            obj.put("method", item.method)
            obj.put("keyUri", item.keyUri ?: JSONObject.NULL)
            obj.put("ivHex", item.ivHex ?: JSONObject.NULL)
            if (item.byteRangeOffset != null && item.byteRangeLength != null) {
                obj.put("byteRangeOffset", item.byteRangeOffset)
                obj.put("byteRangeLength", item.byteRangeLength)
            }
            array.put(obj)
        }
        root.put("items", array)
        return root.toString()
    }

    companion object {
        const val FILE_NAME = "segments.json"

        fun fromMediaPlaylist(playlist: MediaPlaylist): SegmentManifest {
            val items = mutableListOf<DownloadItem>()
            val seenMaps = linkedSetOf<String>()
            var fileIndex = 0
            for (segment in playlist.segments) {
                val map = segment.map
                if (map != null) {
                    val mapKey = map.resolvedUri + "|" + (map.byteRange?.let { "${it.offset}:${it.length}" } ?: "")
                    if (seenMaps.add(mapKey)) {
                        items.add(itemFromMap(map, fileIndex))
                        fileIndex++
                    }
                }
                items.add(itemFromSegment(segment, fileIndex))
                fileIndex++
            }
            return SegmentManifest(
                mediaSequence = playlist.mediaSequence,
                endList = playlist.endList,
                fmp4 = playlist.isFmp4,
                items = items
            )
        }

        fun read(path: File): SegmentManifest? {
            val file = File(path, FILE_NAME)
            if (!file.exists()) {
                return null
            }
            return try {
                parse(file.readText())
            } catch (t: Throwable) {
                t.printStackTrace()
                null
            }
        }

        fun parse(json: String): SegmentManifest {
            val root = JSONObject(json)
            val array = root.getJSONArray("items")
            val items = mutableListOf<DownloadItem>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val hasRange = obj.has("byteRangeOffset") && obj.has("byteRangeLength")
                items.add(
                    DownloadItem(
                        type = obj.getString("type"),
                        url = obj.getString("url"),
                        fileName = obj.getString("fileName"),
                        mediaSequence = obj.optLong("mediaSequence", 0L),
                        method = obj.optString("method", "NONE"),
                        keyUri = obj.optNullableString("keyUri"),
                        ivHex = obj.optNullableString("ivHex"),
                        byteRangeOffset = if (hasRange) obj.getLong("byteRangeOffset") else null,
                        byteRangeLength = if (hasRange) obj.getLong("byteRangeLength") else null
                    )
                )
            }
            return SegmentManifest(
                mediaSequence = root.optLong("mediaSequence", 0L),
                endList = root.optBoolean("endList", false),
                fmp4 = root.optBoolean("fmp4", false),
                items = items
            )
        }

        private fun itemFromMap(map: MapSegment, fileIndex: Int): DownloadItem {
            val method = map.key?.method ?: "NONE"
            return DownloadItem(
                type = "map",
                url = map.resolvedUri,
                fileName = fileName(fileIndex),
                mediaSequence = 0L,
                method = method,
                keyUri = map.key?.uri,
                ivHex = map.iv?.let { Aes128Decryptor.ivToHex(it) },
                byteRangeOffset = map.byteRange?.offset,
                byteRangeLength = map.byteRange?.length
            )
        }

        private fun itemFromSegment(segment: MediaSegment, fileIndex: Int): DownloadItem {
            val method = segment.key?.method ?: "NONE"
            return DownloadItem(
                type = "segment",
                url = segment.resolvedUri,
                fileName = fileName(fileIndex),
                mediaSequence = segment.mediaSequence,
                method = method,
                keyUri = segment.key?.uri,
                ivHex = segment.iv?.let { Aes128Decryptor.ivToHex(it) },
                byteRangeOffset = segment.byteRange?.offset,
                byteRangeLength = segment.byteRange?.length
            )
        }

        private fun fileName(index: Int): String = String.format("%05d.seg", index)

        private fun JSONObject.optNullableString(key: String): String? {
            if (!has(key) || isNull(key)) {
                return null
            }
            val value = optString(key, "")
            return if (value.isEmpty() || value == "null") null else value
        }
    }
}
