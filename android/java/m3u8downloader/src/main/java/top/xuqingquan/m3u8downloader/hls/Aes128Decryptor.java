package top.xuqingquan.m3u8downloader.hls;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-128-CBC decryption for HLS media segments (RFC 8216).
 *
 * IV rules:
 * - If EXT-X-KEY has IV=0x..., use that 16-byte IV.
 * - Otherwise the IV is the segment media sequence number as a 128-bit big-endian integer.
 * Padding is PKCS7 (PKCS5Padding on AES block size).
 */
public final class Aes128Decryptor {

    private Aes128Decryptor() {
    }

    public static byte[] ivFromMediaSequence(long mediaSequence) {
        byte[] iv = new byte[16];
        long value = mediaSequence;
        for (int i = 15; i >= 8; i--) {
            iv[i] = (byte) (value & 0xff);
            value >>>= 8;
        }
        return iv;
    }

    public static byte[] parseIvAttribute(String ivAttr) throws HlsException {
        if (ivAttr == null || ivAttr.trim().isEmpty()) {
            throw new HlsException("IV attribute is empty");
        }
        String hex = ivAttr.trim();
        if (hex.startsWith("0x") || hex.startsWith("0X")) {
            hex = hex.substring(2);
        }
        if (hex.length() == 0 || hex.length() > 32) {
            throw new HlsException("Invalid IV length: " + ivAttr);
        }
        if ((hex.length() & 1) == 1) {
            hex = "0" + hex;
        }
        byte[] raw = hexToBytes(hex);
        byte[] iv = new byte[16];
        System.arraycopy(raw, 0, iv, 16 - raw.length, raw.length);
        return iv;
    }

    public static byte[] ivForSegment(HlsSegment segment) throws HlsException {
        if (segment == null || segment.key == null || !segment.key.isAes128()) {
            throw new HlsException("Segment is not AES-128 encrypted");
        }
        if (segment.key.iv != null && !segment.key.iv.isEmpty()) {
            return parseIvAttribute(segment.key.iv);
        }
        return ivFromMediaSequence(segment.mediaSequence);
    }

    public static byte[] decrypt(byte[] cipherText, byte[] key, byte[] iv) throws HlsException {
        if (key == null || key.length != 16) {
            throw new HlsException("AES-128 key must be 16 bytes");
        }
        if (iv == null || iv.length != 16) {
            throw new HlsException("AES-128 IV must be 16 bytes");
        }
        if (cipherText == null || cipherText.length == 0) {
            throw new HlsException("Ciphertext is empty");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(cipherText);
        } catch (Exception e) {
            throw new HlsException("AES-128 decrypt failed", e);
        }
    }

    public static byte[] encrypt(byte[] plainText, byte[] key, byte[] iv) throws HlsException {
        if (key == null || key.length != 16) {
            throw new HlsException("AES-128 key must be 16 bytes");
        }
        if (iv == null || iv.length != 16) {
            throw new HlsException("AES-128 IV must be 16 bytes");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(plainText);
        } catch (Exception e) {
            throw new HlsException("AES-128 encrypt failed", e);
        }
    }

    public static void decryptFile(File file, byte[] key, byte[] iv) throws HlsException {
        byte[] cipherText = readAll(file);
        if (looksLikePlainMedia(cipherText)) {
            return;
        }
        byte[] plain = decrypt(cipherText, key, iv);
        writeAll(file, plain);
    }

    public static boolean looksLikePlainMedia(byte[] data) {
        if (data == null || data.length == 0) {
            return false;
        }
        if ((data[0] & 0xff) == 0x47) {
            return true;
        }
        if (data.length >= 8) {
            String box = new String(data, 4, 4);
            return "ftyp".equals(box) || "styp".equals(box) || "moof".equals(box)
                    || "mdat".equals(box) || "sidx".equals(box) || "free".equals(box)
                    || "skip".equals(box);
        }
        return false;
    }

    public static String toHex(byte[] data) {
        StringBuilder builder = new StringBuilder(data.length * 2);
        for (int i = 0; i < data.length; i++) {
            builder.append(String.format(Locale.US, "%02x", data[i] & 0xff));
        }
        return builder.toString();
    }

    private static byte[] hexToBytes(String hex) throws HlsException {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(hex.charAt(i), 16);
            int lo = Character.digit(hex.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new HlsException("Invalid hex IV: " + hex);
            }
            out[i / 2] = (byte) ((hi << 4) + lo);
        }
        return out;
    }

    private static byte[] readAll(File file) throws HlsException {
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] data = new byte[(int) file.length()];
            int offset = 0;
            while (offset < data.length) {
                int read = in.read(data, offset, data.length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
            if (offset != data.length) {
                byte[] truncated = new byte[offset];
                System.arraycopy(data, 0, truncated, 0, offset);
                return truncated;
            }
            return data;
        } catch (IOException e) {
            throw new HlsException("Unable to read " + file, e);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void writeAll(File file, byte[] data) throws HlsException {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file);
            out.write(data);
            out.flush();
        } catch (IOException e) {
            throw new HlsException("Unable to write " + file, e);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
