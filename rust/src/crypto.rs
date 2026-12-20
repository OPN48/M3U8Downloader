use aes::Aes128;
use cbc::cipher::{block_padding::Pkcs7, BlockDecryptMut, BlockEncryptMut, KeyIvInit};
use cbc::{Decryptor, Encryptor};

use crate::error::{Error, Result};

type Aes128CbcDec = Decryptor<Aes128>;
type Aes128CbcEnc = Encryptor<Aes128>;

/// IV from a media sequence number: 128-bit big-endian, left-padded with zeros.
pub fn iv_from_media_sequence(sequence: u64) -> [u8; 16] {
    let mut iv = [0u8; 16];
    iv[8..].copy_from_slice(&sequence.to_be_bytes());
    iv
}

/// Parse an HLS hexadecimal-sequence IV (`0x` + up to 32 hex digits).
pub fn parse_iv(value: &str) -> Result<[u8; 16]> {
    let raw = value.trim();
    let hex_digits = raw
        .strip_prefix("0x")
        .or_else(|| raw.strip_prefix("0X"))
        .unwrap_or(raw);
    if hex_digits.is_empty() || hex_digits.len() > 32 {
        return Err(Error::InvalidIv(value.to_string()));
    }
    if !hex_digits.chars().all(|c| c.is_ascii_hexdigit()) {
        return Err(Error::InvalidIv(value.to_string()));
    }
    let padded = if hex_digits.len() % 2 == 1 {
        format!("0{hex_digits}")
    } else {
        hex_digits.to_string()
    };
    let bytes = hex::decode(&padded).map_err(|_| Error::InvalidIv(value.to_string()))?;
    if bytes.len() > 16 {
        return Err(Error::InvalidIv(value.to_string()));
    }
    let mut iv = [0u8; 16];
    iv[16 - bytes.len()..].copy_from_slice(&bytes);
    Ok(iv)
}

pub fn iv_to_hex(iv: &[u8; 16]) -> String {
    format!("0x{}", hex::encode_upper(iv))
}

pub fn decrypt_aes128_cbc(key: &[u8], iv: &[u8; 16], ciphertext: &[u8]) -> Result<Vec<u8>> {
    if key.len() != 16 {
        return Err(Error::InvalidKeyLength(key.len()));
    }
    if ciphertext.is_empty() || ciphertext.len() % 16 != 0 {
        return Err(Error::Decrypt(format!(
            "ciphertext length {} is not a positive multiple of 16",
            ciphertext.len()
        )));
    }
    let mut key_arr = [0u8; 16];
    key_arr.copy_from_slice(key);
    Aes128CbcDec::new((&key_arr).into(), iv.into())
        .decrypt_padded_vec_mut::<Pkcs7>(ciphertext)
        .map_err(|e| Error::Decrypt(e.to_string()))
}

pub fn encrypt_aes128_cbc(key: &[u8; 16], iv: &[u8; 16], plaintext: &[u8]) -> Vec<u8> {
    Aes128CbcEnc::new(key.into(), iv.into()).encrypt_padded_vec_mut::<Pkcs7>(plaintext)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn media_sequence_iv_is_big_endian() {
        assert_eq!(
            iv_to_hex(&iv_from_media_sequence(5)),
            "0x00000000000000000000000000000005"
        );
        assert_eq!(
            iv_to_hex(&iv_from_media_sequence(0)),
            "0x00000000000000000000000000000000"
        );
        assert_eq!(
            iv_from_media_sequence(0x0102_0304_0506_0708)[8..],
            [0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08]
        );
    }

    #[test]
    fn parse_explicit_iv() {
        let iv = parse_iv("0x0123456789ABCDEF0123456789ABCDEF").unwrap();
        assert_eq!(iv_to_hex(&iv), "0x0123456789ABCDEF0123456789ABCDEF");
        let short = parse_iv("0x1").unwrap();
        assert_eq!(iv_to_hex(&short), "0x00000000000000000000000000000001");
    }

    #[test]
    fn aes128_cbc_roundtrip_pkcs7() {
        let key = [
            0x2b, 0x7e, 0x15, 0x16, 0x28, 0xae, 0xd2, 0xa6, 0xab, 0xf7, 0x15, 0x88, 0x09, 0xcf, 0x4f,
            0x3c,
        ];
        let iv = iv_from_media_sequence(7);
        let plain = b"hls-aes-128-cbc-segment-payload";
        let cipher = encrypt_aes128_cbc(&key, &iv, plain);
        assert_eq!(cipher.len() % 16, 0);
        assert_ne!(&cipher[..plain.len().min(cipher.len())], &plain[..]);
        let out = decrypt_aes128_cbc(&key, &iv, &cipher).unwrap();
        assert_eq!(out, plain);
    }

    #[test]
    fn rejects_wrong_key_length_and_bad_padding() {
        let iv = [0u8; 16];
        let err = decrypt_aes128_cbc(&[0u8; 8], &iv, &[0u8; 16]).unwrap_err();
        assert!(matches!(err, Error::InvalidKeyLength(8)));

        let key = [0u8; 16];
        let err = decrypt_aes128_cbc(&key, &iv, &[0u8; 15]).unwrap_err();
        assert!(matches!(err, Error::Decrypt(_)));
    }
}
