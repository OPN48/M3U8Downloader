package top.xuqingquan.m3u8.crypto;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.util.Arrays;

/**
 * HLS AES-128-CBC helpers (RFC 8216).
 */
public final class Aes128 {
    public static final int BLOCK_SIZE = 16;

    private Aes128() {
    }

    /**
     * Media Sequence Number encoded as a 128-bit big-endian integer.
     */
    public static byte[] ivFromMediaSequence(long mediaSequence) {
        byte[] iv = new byte[BLOCK_SIZE];
        long value = mediaSequence;
        for (int i = BLOCK_SIZE - 1; i >= 0; i--) {
            iv[i] = (byte) (value & 0xff);
            value >>>= 8;
        }
        return iv;
    }

    /**
     * Parse {@code IV=0x...} hex. Shorter values are left-padded with zeros to 16 bytes.
     */
    public static byte[] parseIv(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("IV is null");
        }
        String hex = raw.trim();
        if (hex.startsWith("0x") || hex.startsWith("0X")) {
            hex = hex.substring(2);
        }
        if (hex.isEmpty()) {
            throw new IllegalArgumentException("IV is empty");
        }
        if ((hex.length() & 1) == 1) {
            hex = "0" + hex;
        }
        byte[] parsed = decodeHex(hex);
        if (parsed.length > BLOCK_SIZE) {
            throw new IllegalArgumentException("IV is longer than 16 bytes: " + raw);
        }
        if (parsed.length == BLOCK_SIZE) {
            return parsed;
        }
        byte[] iv = new byte[BLOCK_SIZE];
        System.arraycopy(parsed, 0, iv, BLOCK_SIZE - parsed.length, parsed.length);
        return iv;
    }

    public static String toHex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2 + 2);
        sb.append("0x");
        for (byte b : data) {
            sb.append(String.format("%02X", b & 0xff));
        }
        return sb.toString();
    }

    public static byte[] decrypt(byte[] ciphertext, byte[] key, byte[] iv) {
        if (key == null || key.length != BLOCK_SIZE) {
            throw new IllegalArgumentException("AES-128 key must be 16 bytes");
        }
        if (iv == null || iv.length != BLOCK_SIZE) {
            throw new IllegalArgumentException("AES-128 IV must be 16 bytes");
        }
        if (ciphertext == null || ciphertext.length == 0) {
            throw new IllegalArgumentException("ciphertext is empty");
        }
        if (ciphertext.length % BLOCK_SIZE != 0) {
            throw new IllegalArgumentException("ciphertext length is not a multiple of 16");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(ciphertext);
        } catch (Exception e) {
            throw new IllegalArgumentException("AES-128-CBC decryption failed: " + e.getMessage(), e);
        }
    }

    public static byte[] encrypt(byte[] plaintext, byte[] key, byte[] iv) {
        if (key == null || key.length != BLOCK_SIZE) {
            throw new IllegalArgumentException("AES-128 key must be 16 bytes");
        }
        if (iv == null || iv.length != BLOCK_SIZE) {
            throw new IllegalArgumentException("AES-128 IV must be 16 bytes");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(plaintext);
        } catch (Exception e) {
            throw new IllegalArgumentException("AES-128-CBC encryption failed: " + e.getMessage(), e);
        }
    }

    public static byte[] requireKey(byte[] key) {
        if (key == null || key.length != BLOCK_SIZE) {
            int n = key == null ? 0 : key.length;
            throw new IllegalArgumentException("AES-128 key must be 16 bytes, got " + n);
        }
        return Arrays.copyOf(key, key.length);
    }

    private static byte[] decodeHex(String hex) {
        int len = hex.length();
        if ((len & 1) != 0) {
            throw new IllegalArgumentException("odd hex length");
        }
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(hex.charAt(i), 16);
            int lo = Character.digit(hex.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("invalid hex IV: " + hex);
            }
            out[i / 2] = (byte) ((hi << 4) + lo);
        }
        return out;
    }
}
