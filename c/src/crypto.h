#ifndef M3U8_CRYPTO_H
#define M3U8_CRYPTO_H

#include <stddef.h>

/* AES-128-CBC decrypt with PKCS7 unpadding. key and iv are 16 bytes.
 * On success *out is malloc'd and *out_len is the plaintext length. */
int aes128_cbc_decrypt(const unsigned char key[16], const unsigned char iv[16],
                       const unsigned char *in, size_t in_len,
                       unsigned char **out, size_t *out_len);

/* AES-128-CBC encrypt with PKCS7 padding (used by tests). */
int aes128_cbc_encrypt(const unsigned char key[16], const unsigned char iv[16],
                       const unsigned char *in, size_t in_len,
                       unsigned char **out, size_t *out_len);

#endif
