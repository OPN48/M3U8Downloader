#include "crypto.h"

#include "util.h"

#include <openssl/evp.h>
#include <stdlib.h>
#include <string.h>

static int aes128_cbc_crypt(int encrypt, const unsigned char key[16], const unsigned char iv[16],
                            const unsigned char *in, size_t in_len,
                            unsigned char **out, size_t *out_len) {
    if (!key || !iv || !out || !out_len) {
        return -1;
    }
    if (!encrypt && (in_len == 0 || in_len % 16 != 0)) {
        return -1;
    }

    EVP_CIPHER_CTX *ctx = EVP_CIPHER_CTX_new();
    if (!ctx) {
        return -1;
    }

    int rc = -1;
    unsigned char *buf = NULL;
    int len1 = 0, len2 = 0;
    int max_out = (int)in_len + 16;
    buf = xmalloc((size_t)max_out);

    if (encrypt) {
        if (EVP_EncryptInit_ex(ctx, EVP_aes_128_cbc(), NULL, key, iv) != 1) {
            goto done;
        }
        if (EVP_EncryptUpdate(ctx, buf, &len1, in, (int)in_len) != 1) {
            goto done;
        }
        if (EVP_EncryptFinal_ex(ctx, buf + len1, &len2) != 1) {
            goto done;
        }
    } else {
        if (EVP_DecryptInit_ex(ctx, EVP_aes_128_cbc(), NULL, key, iv) != 1) {
            goto done;
        }
        if (EVP_DecryptUpdate(ctx, buf, &len1, in, (int)in_len) != 1) {
            goto done;
        }
        if (EVP_DecryptFinal_ex(ctx, buf + len1, &len2) != 1) {
            goto done;
        }
    }

    *out = buf;
    *out_len = (size_t)(len1 + len2);
    buf = NULL;
    rc = 0;

done:
    EVP_CIPHER_CTX_free(ctx);
    free(buf);
    return rc;
}

int aes128_cbc_decrypt(const unsigned char key[16], const unsigned char iv[16],
                       const unsigned char *in, size_t in_len,
                       unsigned char **out, size_t *out_len) {
    return aes128_cbc_crypt(0, key, iv, in, in_len, out, out_len);
}

int aes128_cbc_encrypt(const unsigned char key[16], const unsigned char iv[16],
                       const unsigned char *in, size_t in_len,
                       unsigned char **out, size_t *out_len) {
    return aes128_cbc_crypt(1, key, iv, in, in_len, out, out_len);
}
