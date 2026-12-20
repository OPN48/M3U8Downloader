package m3u8downloader

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MergeTest {
    @Test
    fun concatenatesTsSegmentsInOrder() {
        val dir = createTempDirectory("m3u8-merge-ts").toFile()
        try {
            val a = File(dir, "00000_seg0.ts").apply { writeBytes(byteArrayOf(0x47, 0x01, 0x02)) }
            val b = File(dir, "00001_seg1.ts").apply { writeBytes(byteArrayOf(0x47, 0x03)) }
            val c = File(dir, "00002_seg2.ts").apply { writeBytes(byteArrayOf(0x47, 0x04, 0x05, 0x06)) }
            val out = File(dir, "out.ts")
            Merger.concatenate(listOf(a, b, c), out)
            assertContentEquals(
                byteArrayOf(0x47, 0x01, 0x02, 0x47, 0x03, 0x47, 0x04, 0x05, 0x06),
                out.readBytes(),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun concatenatesFmp4InitThenFragments() {
        val dir = createTempDirectory("m3u8-merge-fmp4").toFile()
        try {
            val init = File(dir, "00000_init.mp4").apply { writeBytes("INIT".toByteArray()) }
            val s0 = File(dir, "00001_seg0.m4s").apply { writeBytes("SEG0".toByteArray()) }
            val s1 = File(dir, "00002_seg1.m4s").apply { writeBytes("SEG1".toByteArray()) }
            val out = File(dir, "out.mp4")
            Merger.concatenate(listOf(init, s0, s1), out)
            assertEquals("INITSEG0SEG1", out.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun uniqueIndexPrefixedNamesStayOrdered() {
        val names = listOf(
            Merger.uniqueSegmentName(0, "seg.ts"),
            Merger.uniqueSegmentName(1, "seg.ts"),
            Merger.uniqueSegmentName(2, "clips/query.ts?token=abc"),
            Merger.uniqueSegmentName(10, "other.ts"),
        )
        assertEquals("00000_seg.ts", names[0])
        assertEquals("00001_seg.ts", names[1])
        assertEquals("00002_query.ts", names[2])
        assertEquals(names.sorted(), names)
        assertTrue(names[0] < names[3])
    }

    @Test
    fun missingSegmentFailsMerge() {
        val dir = createTempDirectory("m3u8-merge-missing").toFile()
        try {
            val present = File(dir, "00000_seg0.ts").apply { writeBytes(byteArrayOf(1)) }
            val missing = File(dir, "00001_seg1.ts")
            val error = kotlin.test.assertFailsWith<DownloadException> {
                Merger.concatenate(listOf(present, missing), File(dir, "out.ts"))
            }
            assertTrue(error.message!!.contains("Missing segment"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
