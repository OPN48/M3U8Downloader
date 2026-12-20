package top.xuqingquan.m3u8downloader.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class UtilsMd5Test {

    @Test
    public void padsLeadingZerosTo32HexChars() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", Utils.md5(""));
        String hash = Utils.md5("a");
        assertEquals(32, hash.length());
        assertEquals("0cc175b9c0f1b6a831c399e269772661", hash);
    }
}
