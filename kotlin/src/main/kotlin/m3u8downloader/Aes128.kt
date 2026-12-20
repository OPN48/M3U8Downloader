package m3u8downloader

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object Aes128 {
    fun parseIv(raw: String): ByteArray {
        var hex = raw.trim()
        if (hex.startsWith("0x") || hex.startsWith("0X")) {
            hex = hex.substring(2)
        }
        if (hex.isEmpty() || hex.length > 32 || !hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            throw PlaylistException("Invalid IV: $raw")
        }
        hex = hex.padStart(32, '0')
        return ByteArray(16) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    fun ivFromMediaSequence(sequence: Long): ByteArray {
        val iv = ByteArray(16)
        var value = sequence
        for (i in 15 downTo 0) {
            iv[i] = (value and 0xFF).toByte()
            value = value ushr 8
        }
        return iv
    }

    fun ivToHex(iv: ByteArray): String {
        return "0x" + iv.joinToString("") { byte -> "%02X".format(byte.toInt() and 0xFF) }
    }

    fun decrypt(cipherText: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        if (key.size != 16) {
            throw DownloadException("AES-128 key must be 16 bytes, got ${key.size}")
        }
        if (iv.size != 16) {
            throw DownloadException("AES-128 IV must be 16 bytes, got ${iv.size}")
        }
        if (cipherText.isEmpty() || cipherText.size % 16 != 0) {
            throw DownloadException("AES-128 ciphertext length must be a positive multiple of 16")
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return try {
            cipher.doFinal(cipherText)
        } catch (e: Exception) {
            throw DownloadException("AES-128 decrypt failed (bad key, IV, or PKCS7 padding)", e)
        }
    }

    fun encrypt(plainText: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(plainText)
    }
}
