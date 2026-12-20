package top.xuqingquan.m3u8downloader.hls;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class Aes128DecryptorTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void mediaSequenceIvIs128BitBigEndian() {
        assertEquals(
                "00000000000000000000000000000005",
                Aes128Decryptor.toHex(Aes128Decryptor.ivFromMediaSequence(5))
        );
        assertEquals(
                "00000000000000000000000000000100",
                Aes128Decryptor.toHex(Aes128Decryptor.ivFromMediaSequence(256))
        );
    }

    @Test
    public void parsesExplicitIvAttribute() throws Exception {
        byte[] iv = Aes128Decryptor.parseIvAttribute("0x0123456789ABCDEF0123456789ABCDEF");
        assertEquals("0123456789abcdef0123456789abcdef", Aes128Decryptor.toHex(iv));
    }

    @Test
    public void roundTripPkcs7Decrypt() throws Exception {
        byte[] key = hex("000102030405060708090a0b0c0d0e0f");
        byte[] iv = Aes128Decryptor.ivFromMediaSequence(5);
        byte[] plain = "hls-aes-128-segment-payload".getBytes("UTF-8");
        byte[] cipher = Aes128Decryptor.encrypt(plain, key, iv);
        byte[] decrypted = Aes128Decryptor.decrypt(cipher, key, iv);
        assertArrayEquals(plain, decrypted);
    }

    @Test
    public void decryptsFileInPlaceAndSkipsPlainTs() throws Exception {
        byte[] key = hex("101112131415161718191a1b1c1d1e1f");
        byte[] iv = Aes128Decryptor.parseIvAttribute("0x0123456789ABCDEF0123456789ABCDEF");
        byte[] plain = new byte[188];
        Arrays.fill(plain, (byte) 0x11);
        plain[0] = 0x47;
        byte[] cipher = Aes128Decryptor.encrypt(plain, key, iv);

        File encrypted = folder.newFile("seg.ts");
        write(encrypted, cipher);
        Aes128Decryptor.decryptFile(encrypted, key, iv);
        assertArrayEquals(plain, read(encrypted));

        File alreadyPlain = folder.newFile("plain.ts");
        write(alreadyPlain, plain);
        Aes128Decryptor.decryptFile(alreadyPlain, key, iv);
        assertArrayEquals(plain, read(alreadyPlain));
        assertTrue(Aes128Decryptor.looksLikePlainMedia(plain));
    }

    private static byte[] hex(String value) throws Exception {
        return Aes128Decryptor.parseIvAttribute(value);
    }

    private static void write(File file, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(file);
        out.write(data);
        out.close();
    }

    private static byte[] read(File file) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(file);
        byte[] data = new byte[(int) file.length()];
        int offset = 0;
        while (offset < data.length) {
            int read = in.read(data, offset, data.length - offset);
            if (read < 0) {
                break;
            }
            offset += read;
        }
        in.close();
        return data;
    }
}
