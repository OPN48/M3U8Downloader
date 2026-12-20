package top.xuqingquan.m3u8downloader

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Aes128DecryptorTest {

    @Test
    fun roundTrip_pkcs7() {
        val key = ByteArray(16) { it.toByte() }
        val iv = Aes128Decryptor.ivFromMediaSequence(5)
        val plain = "hello hls segment".toByteArray()
        val cipher = Aes128Decryptor.encrypt(plain, key, iv)
        val decrypted = Aes128Decryptor.decrypt(cipher, key, iv)
        assertArrayEquals(plain, decrypted)
    }

    @Test
    fun parseIv_hexWithPrefix() {
        val iv = Aes128Decryptor.parseIv("0x0123456789ABCDEF0123456789ABCDEF")
        assertEquals("0x0123456789ABCDEF0123456789ABCDEF", Aes128Decryptor.ivToHex(iv))
    }

    @Test
    fun mediaSequenceIv_isBigEndian() {
        val iv = Aes128Decryptor.ivFromMediaSequence(7)
        assertEquals("0x00000000000000000000000000000007", Aes128Decryptor.ivToHex(iv))
    }
}
