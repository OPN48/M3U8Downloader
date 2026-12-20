import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from m3u8_downloader.crypto import (
    CryptoError,
    decrypt_aes128_cbc,
    encrypt_aes128_cbc,
    iv_from_media_sequence,
    parse_iv_attribute,
    pkcs7_unpad,
    segment_iv,
)


class CryptoTests(unittest.TestCase):
    def test_aes128_cbc_pkcs7_roundtrip(self):
        key = b"0123456789abcdef"
        iv = iv_from_media_sequence(9)
        plaintext = b"HLS media segment payload"
        ciphertext = encrypt_aes128_cbc(plaintext, key, iv)
        self.assertEqual(len(ciphertext) % 16, 0)
        self.assertNotEqual(ciphertext, plaintext)
        recovered = decrypt_aes128_cbc(ciphertext, key, iv)
        self.assertEqual(recovered, plaintext)

    def test_roundtrip_exact_block_multiple(self):
        key = bytes(range(16))
        iv = bytes(reversed(range(16)))
        plaintext = b"A" * 16
        ciphertext = encrypt_aes128_cbc(plaintext, key, iv)
        self.assertEqual(len(ciphertext), 32)
        self.assertEqual(decrypt_aes128_cbc(ciphertext, key, iv), plaintext)

    def test_media_sequence_iv_is_big_endian_not_the_key(self):
        key = b"0123456789abcdef"
        seq_iv = segment_iv(None, 1)
        self.assertEqual(seq_iv, b"\x00" * 15 + b"\x01")
        self.assertEqual(iv_from_media_sequence(0), b"\x00" * 16)
        self.assertNotEqual(seq_iv, key)

        plaintext = b"segment-one"
        ciphertext = encrypt_aes128_cbc(plaintext, key, seq_iv)
        self.assertEqual(decrypt_aes128_cbc(ciphertext, key, seq_iv), plaintext)
        with self.assertRaises(CryptoError):
            decrypt_aes128_cbc(ciphertext, key, key)

    def test_parse_iv_hex(self):
        iv = parse_iv_attribute("0x99b74007b6254e4bd1c6e03631cad15b")
        self.assertEqual(len(iv), 16)
        self.assertEqual(iv.hex(), "99b74007b6254e4bd1c6e03631cad15b")
        padded = parse_iv_attribute("2A")
        self.assertEqual(padded, b"\x00" * 15 + b"\x2a")

    def test_invalid_pkcs7_rejected(self):
        with self.assertRaises(CryptoError):
            pkcs7_unpad(b"\x00" * 16)


if __name__ == "__main__":
    unittest.main()
