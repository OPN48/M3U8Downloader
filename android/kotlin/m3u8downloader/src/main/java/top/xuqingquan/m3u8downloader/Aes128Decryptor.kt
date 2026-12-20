package top.xuqingquan.m3u8downloader

import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-128-CBC helpers for HLS Media Segments (RFC 8216).
 */
object Aes128Decryptor {

    @JvmStatic
    fun parseIv(value: String): ByteArray {
        var text = value.trim()
        if (text.startsWith("0x") || text.startsWith("0X")) {
            text = text.substring(2)
        }
        if (text.isEmpty()) {
            throw PlaylistException("IV attribute is empty")
        }
        if (text.length % 2 == 1) {
            text = "0$text"
        }
        val raw = try {
            hexToBytes(text)
        } catch (e: Exception) {
            throw PlaylistException("IV attribute is not valid hexadecimal: $value")
        }
        val iv = ByteArray(16)
        when {
            raw.size == 16 -> return raw
            raw.size > 16 -> System.arraycopy(raw, raw.size - 16, iv, 0, 16)
            else -> System.arraycopy(raw, 0, iv, 16 - raw.size, raw.size)
        }
        return iv
    }

    @JvmStatic
    fun ivFromMediaSequence(sequence: Long): ByteArray {
        if (sequence < 0) {
            throw PlaylistException("Media Sequence Number must be >= 0")
        }
        val iv = ByteArray(16)
        var value = sequence
        for (i in 15 downTo 0) {
            iv[i] = (value and 0xff).toByte()
            value = value ushr 8
        }
        return iv
    }

    @JvmStatic
    fun looksLikePlainMedia(data: ByteArray): Boolean {
        if (data.isEmpty()) {
            return false
        }
        if ((data[0].toInt() and 0xff) == 0x47) {
            return true
        }
        if (data.size >= 8) {
            val box = String(data, 4, 4, Charsets.US_ASCII)
            return box == "ftyp" || box == "styp" || box == "moof" || box == "mdat" ||
                box == "sidx" || box == "free" || box == "skip"
        }
        return false
    }

    @JvmStatic
    fun ivToHex(iv: ByteArray): String {
        val sb = StringBuilder("0x")
        for (b in iv) {
            sb.append(String.format("%02X", b.toInt() and 0xff))
        }
        return sb.toString()
    }

    @JvmStatic
    fun normalizeKey(keyBytes: ByteArray): ByteArray {
        if (keyBytes.size == 16) {
            return keyBytes
        }
        val stripped = trimAsciiWhitespace(keyBytes)
        if (stripped.size == 16) {
            return stripped
        }
        throw DownloadException("AES-128 key must be 16 bytes, got ${keyBytes.size}")
    }

    @JvmStatic
    fun decrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        if (ciphertext.isEmpty()) {
            return ciphertext
        }
        if (ciphertext.size % 16 != 0) {
            throw DownloadException("AES-128-CBC ciphertext length must be a multiple of 16")
        }
        if (iv.size != 16) {
            throw DownloadException("AES-128 IV must be 16 bytes")
        }
        val keyBytes = normalizeKey(key)
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        val padded = cipher.doFinal(ciphertext)
        return pkcs7Unpad(padded)
    }

    @JvmStatic
    fun encrypt(plaintext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val keyBytes = normalizeKey(key)
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(pkcs7Pad(plaintext))
    }

    fun decryptFile(file: File, key: ByteArray, iv: ByteArray) {
        val cipherBytes = file.readBytes()
        if (looksLikePlainMedia(cipherBytes)) {
            return
        }
        val decrypted = decrypt(cipherBytes, key, iv)
        val tmp = File(file.parentFile, file.name + ".dec")
        tmp.writeBytes(decrypted)
        if (!file.delete() || !tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    internal fun pkcs7Pad(data: ByteArray, blockSize: Int = 16): ByteArray {
        val padLen = blockSize - (data.size % blockSize)
        val out = ByteArray(data.size + padLen)
        System.arraycopy(data, 0, out, 0, data.size)
        for (i in data.size until out.size) {
            out[i] = padLen.toByte()
        }
        return out
    }

    internal fun pkcs7Unpad(data: ByteArray, blockSize: Int = 16): ByteArray {
        if (data.isEmpty()) {
            throw DownloadException("Cannot unpad empty AES plaintext")
        }
        if (data.size % blockSize != 0) {
            throw DownloadException("AES plaintext length is not a multiple of the block size")
        }
        val padLen = data[data.size - 1].toInt() and 0xff
        if (padLen < 1 || padLen > blockSize) {
            throw DownloadException("Invalid PKCS7 padding length")
        }
        for (i in data.size - padLen until data.size) {
            if ((data[i].toInt() and 0xff) != padLen) {
                throw DownloadException("Invalid PKCS7 padding bytes")
            }
        }
        return data.copyOf(data.size - padLen)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        var i = 0
        while (i < hex.length) {
            val hi = Character.digit(hex[i], 16)
            val lo = Character.digit(hex[i + 1], 16)
            if (hi < 0 || lo < 0) {
                throw IllegalArgumentException("invalid hex")
            }
            out[i / 2] = ((hi shl 4) + lo).toByte()
            i += 2
        }
        return out
    }

    private fun trimAsciiWhitespace(data: ByteArray): ByteArray {
        var start = 0
        var end = data.size
        while (start < end && isAsciiWhitespace(data[start])) start++
        while (end > start && isAsciiWhitespace(data[end - 1])) end--
        return data.copyOfRange(start, end)
    }

    private fun isAsciiWhitespace(b: Byte): Boolean {
        val v = b.toInt() and 0xff
        return v == 0x09 || v == 0x0a || v == 0x0d || v == 0x20
    }
}
