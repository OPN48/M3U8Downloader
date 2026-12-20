package top.xuqingquan.m3u8.crypto;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Aes128Test {
    @Test
    void ivFromMediaSequenceIsBigEndian128() {
        assertEquals("0x00000000000000000000000000000000", Aes128.toHex(Aes128.ivFromMediaSequence(0)));
        assertEquals("0x00000000000000000000000000000005", Aes128.toHex(Aes128.ivFromMediaSequence(5)));
        assertEquals("0x00000000000000000000000000000100", Aes128.toHex(Aes128.ivFromMediaSequence(256)));
    }

    @Test
    void parseExplicitIv() {
        byte[] iv = Aes128.parseIv("0x0123456789ABCDEF0123456789ABCDEF");
        assertEquals("0x0123456789ABCDEF0123456789ABCDEF", Aes128.toHex(iv));
        assertEquals(16, iv.length);
    }

    @Test
    void roundTripPkcs7() {
        byte[] key = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
        byte[] iv = Aes128.ivFromMediaSequence(7);
        byte[] plain = "hello hls segment payload".getBytes(StandardCharsets.UTF_8);
        byte[] cipher = Aes128.encrypt(plain, key, iv);
        byte[] decoded = Aes128.decrypt(cipher, key, iv);
        assertArrayEquals(plain, decoded);
    }

    @Test
    void explicitIvWinsOverSequence() {
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) {
            key[i] = (byte) i;
        }
        byte[] explicit = Aes128.parseIv("0x0123456789ABCDEF0123456789ABCDEF");
        byte[] sequenceIv = Aes128.ivFromMediaSequence(0);
        byte[] plain = new byte[] {1, 2, 3, 4, 5};
        byte[] cipher = Aes128.encrypt(plain, key, explicit);
        assertArrayEquals(plain, Aes128.decrypt(cipher, key, explicit));
        assertThrows(IllegalArgumentException.class, () -> Aes128.decrypt(cipher, key, sequenceIv));
    }

    @Test
    void rejectsWrongKeyLength() {
        assertThrows(IllegalArgumentException.class, () -> Aes128.requireKey(new byte[8]));
    }
}
