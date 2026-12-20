package m3u8downloader

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CryptoTest {
    private val key = ByteArray(16) { (it + 1).toByte() }
    private val iv = Aes128.parseIv("0x0123456789ABCDEF0123456789ABCDEF")

    @Test
    fun parseIvPadsAndAcceptsUpperOrLowerPrefix() {
        assertEquals("0x00000000000000000000000000000005", Aes128.ivToHex(Aes128.parseIv("0x5")))
        assertEquals("0x0123456789ABCDEF0123456789ABCDEF", Aes128.ivToHex(Aes128.parseIv("0X0123456789abcdef0123456789abcdef")))
    }

    @Test
    fun mediaSequenceIvIs128BitBigEndian() {
        assertEquals("0x00000000000000000000000000000000", Aes128.ivToHex(Aes128.ivFromMediaSequence(0)))
        assertEquals("0x00000000000000000000000000000005", Aes128.ivToHex(Aes128.ivFromMediaSequence(5)))
        assertEquals("0x00000000000000000000000000000100", Aes128.ivToHex(Aes128.ivFromMediaSequence(256)))
    }

    @Test
    fun aes128CbcPkcs7RoundTrip() {
        val plain = "HLS AES-128 segment payload".toByteArray()
        val cipher = Aes128.encrypt(plain, key, iv)
        assertTrue(cipher.size % 16 == 0)
        assertTrue(cipher.size > plain.size)
        val decrypted = Aes128.decrypt(cipher, key, iv)
        assertContentEquals(plain, decrypted)
    }

    @Test
    fun pkcs7UnpadsFullBlock() {
        val plain = ByteArray(16) { 0x41 }
        val cipher = Aes128.encrypt(plain, key, iv)
        assertEquals(32, cipher.size)
        assertContentEquals(plain, Aes128.decrypt(cipher, key, iv))
    }

    @Test
    fun wrongKeyFailsPkcs7() {
        val cipher = Aes128.encrypt("secret-bytes".toByteArray(), key, iv)
        val wrong = ByteArray(16) { 0x7F }
        assertFailsWith<DownloadException> {
            Aes128.decrypt(cipher, wrong, iv)
        }
    }

    @Test
    fun rejectsNonBlockCiphertext() {
        assertFailsWith<DownloadException> {
            Aes128.decrypt(ByteArray(15), key, iv)
        }
    }
}
