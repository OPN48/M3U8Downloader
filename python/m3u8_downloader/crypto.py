"""AES-128-CBC helpers for HLS Media Segments (RFC 8216)."""


def _aes_mod():
    try:
        from Crypto.Cipher import AES
    except ImportError as exc:
        raise ImportError(
            "pycryptodome is required for AES-128 decryption. "
            "Install dependencies with: pip install -r requirements.txt"
        ) from exc
    return AES


class CryptoError(ValueError):
    """Raised when HLS decryption cannot proceed."""


def parse_iv_attribute(value):
    """Parse an EXT-X-KEY IV attribute into 16 bytes.

    The attribute is a hexadecimal-sequence, optionally prefixed with 0x/0X.
    """
    if value is None:
        raise CryptoError("IV attribute is empty")
    text = str(value).strip()
    if text.lower().startswith("0x"):
        text = text[2:]
    if not text:
        raise CryptoError("IV attribute is empty")
    if len(text) % 2:
        text = "0" + text
    try:
        raw = bytes.fromhex(text)
    except ValueError as exc:
        raise CryptoError("IV attribute is not valid hexadecimal: %r" % value) from exc
    if len(raw) > 16:
        raw = raw[-16:]
    if len(raw) < 16:
        raw = raw.rjust(16, b"\x00")
    return raw


def iv_from_media_sequence(sequence):
    """Return the 16-byte big-endian IV derived from a Media Sequence Number."""
    seq = int(sequence)
    if seq < 0:
        raise CryptoError("Media Sequence Number must be >= 0")
    return seq.to_bytes(16, "big")


def segment_iv(iv_bytes, media_sequence):
    """Choose the AES IV: explicit IV attribute, else Media Sequence Number."""
    if iv_bytes is not None:
        if len(iv_bytes) != 16:
            raise CryptoError("AES-128 IV must be 16 bytes")
        return iv_bytes
    return iv_from_media_sequence(media_sequence)


def pkcs7_pad(data, block_size=16):
    if block_size <= 0 or block_size > 255:
        raise CryptoError("invalid PKCS7 block size")
    pad_len = block_size - (len(data) % block_size)
    return data + bytes([pad_len]) * pad_len


def pkcs7_unpad(data, block_size=16):
    if not data:
        raise CryptoError("cannot unpad empty AES plaintext")
    if len(data) % block_size:
        raise CryptoError("AES plaintext length is not a multiple of the block size")
    pad_len = data[-1]
    if pad_len < 1 or pad_len > block_size:
        raise CryptoError("invalid PKCS7 padding length")
    if data[-pad_len:] != bytes([pad_len]) * pad_len:
        raise CryptoError("invalid PKCS7 padding bytes")
    return data[:-pad_len]


def normalize_aes128_key(key_bytes):
    """Return a 16-byte AES-128 key from the fetched key resource."""
    if key_bytes is None:
        raise CryptoError("AES-128 key is missing")
    data = bytes(key_bytes)
    if len(data) == 16:
        return data
    stripped = data.strip()
    if len(stripped) == 16:
        return stripped
    raise CryptoError("AES-128 key must be 16 bytes, got %d" % len(data))


def decrypt_aes128_cbc(ciphertext, key, iv):
    """Decrypt AES-128-CBC ciphertext and strip PKCS7 padding."""
    if ciphertext is None:
        raise CryptoError("ciphertext is missing")
    data = bytes(ciphertext)
    if not data:
        return b""
    if len(data) % 16:
        raise CryptoError("AES-128-CBC ciphertext length must be a multiple of 16")
    key_bytes = normalize_aes128_key(key)
    iv_bytes = bytes(iv)
    if len(iv_bytes) != 16:
        raise CryptoError("AES-128 IV must be 16 bytes")
    aes = _aes_mod()
    cipher = aes.new(key_bytes, aes.MODE_CBC, iv_bytes)
    padded = cipher.decrypt(data)
    return pkcs7_unpad(padded)


def encrypt_aes128_cbc(plaintext, key, iv):
    """Encrypt with AES-128-CBC and PKCS7 padding (used by tests)."""
    aes = _aes_mod()
    key_bytes = normalize_aes128_key(key)
    iv_bytes = bytes(iv)
    if len(iv_bytes) != 16:
        raise CryptoError("AES-128 IV must be 16 bytes")
    cipher = aes.new(key_bytes, aes.MODE_CBC, iv_bytes)
    return cipher.encrypt(pkcs7_pad(bytes(plaintext)))
