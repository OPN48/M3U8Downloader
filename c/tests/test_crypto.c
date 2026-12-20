#include "test_common.h"

#include "crypto.h"
#include "parser.h"

#include <string.h>

static void test_roundtrip(void) {
    unsigned char key[16] = {
        0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07,
        0x08, 0x09, 0x0a, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f
    };
    unsigned char iv[16];
    iv_from_media_sequence(5, iv);
    CHECK(iv[15] == 5);
    CHECK(iv[0] == 0);

    const unsigned char plain[] = "HLS AES-128-CBC segment payload";
    unsigned char *cipher = NULL, *out = NULL;
    size_t cipher_len = 0, out_len = 0;
    CHECK(aes128_cbc_encrypt(key, iv, plain, sizeof(plain) - 1, &cipher, &cipher_len) == 0);
    CHECK(cipher_len % 16 == 0);
    CHECK(cipher_len > sizeof(plain) - 1);
    CHECK(aes128_cbc_decrypt(key, iv, cipher, cipher_len, &out, &out_len) == 0);
    CHECK_EQ_INT(out_len, sizeof(plain) - 1);
    CHECK(memcmp(out, plain, out_len) == 0);
    free(cipher);
    free(out);
}

static void test_explicit_iv(void) {
    unsigned char key[16];
    unsigned char iv[16];
    memset(key, 0x11, 16);
    memset(iv, 0, 16);
    iv[0] = 0x01;
    iv[1] = 0x23;
    iv[15] = 0xef;

    unsigned char plain[16];
    memset(plain, 0x42, 16);
    unsigned char *cipher = NULL, *out = NULL;
    size_t cipher_len = 0, out_len = 0;
    CHECK(aes128_cbc_encrypt(key, iv, plain, 16, &cipher, &cipher_len) == 0);
    CHECK(aes128_cbc_decrypt(key, iv, cipher, cipher_len, &out, &out_len) == 0);
    CHECK_EQ_INT(out_len, 16);
    CHECK(memcmp(out, plain, 16) == 0);

    unsigned char bad_iv[16];
    memset(bad_iv, 0, 16);
    unsigned char *bad = NULL;
    size_t bad_len = 0;
    /* Wrong IV must not recover the original plaintext. */
    if (aes128_cbc_decrypt(key, bad_iv, cipher, cipher_len, &bad, &bad_len) == 0) {
        CHECK(bad_len != 16 || memcmp(bad, plain, 16) != 0);
        free(bad);
    }
    free(cipher);
    free(out);
}

static void test_reject_bad_padding(void) {
    unsigned char key[16] = {0};
    unsigned char iv[16] = {0};
    unsigned char junk[16];
    memset(junk, 0xff, 16);
    unsigned char *out = NULL;
    size_t out_len = 0;
    CHECK(aes128_cbc_decrypt(key, iv, junk, 16, &out, &out_len) != 0);
    CHECK(aes128_cbc_decrypt(key, iv, junk, 15, &out, &out_len) != 0);
}

int main(void) {
    test_roundtrip();
    test_explicit_iv();
    test_reject_bad_padding();
    if (g_fails) {
        fprintf(stderr, "%d/%d checks failed\n", g_fails, g_checks);
        return 1;
    }
    printf("crypto: %d checks passed\n", g_checks);
    return 0;
}
