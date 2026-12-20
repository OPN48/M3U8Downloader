use m3u8downloader::crypto::{
    decrypt_aes128_cbc, encrypt_aes128_cbc, iv_from_media_sequence, iv_to_hex, parse_iv,
};

#[test]
fn pkcs7_roundtrip_with_sequence_iv() {
    let key = *b"0123456789abcdef";
    let iv = iv_from_media_sequence(5);
    let plaintext = b"transport-stream-bytes-for-hls";
    let ciphertext = encrypt_aes128_cbc(&key, &iv, plaintext);
    assert_eq!(ciphertext.len() % 16, 0);
    let decrypted = decrypt_aes128_cbc(&key, &iv, &ciphertext).unwrap();
    assert_eq!(decrypted, plaintext);
}

#[test]
fn explicit_iv_differs_from_media_sequence_iv() {
    let key = *b"0123456789abcdef";
    let seq_iv = iv_from_media_sequence(0);
    let explicit = parse_iv("0x0123456789ABCDEF0123456789ABCDEF").unwrap();
    assert_ne!(seq_iv, explicit);

    let plaintext = b"same-plain";
    let c1 = encrypt_aes128_cbc(&key, &seq_iv, plaintext);
    let c2 = encrypt_aes128_cbc(&key, &explicit, plaintext);
    assert_ne!(c1, c2);
    assert_eq!(decrypt_aes128_cbc(&key, &explicit, &c2).unwrap(), plaintext);
    assert!(decrypt_aes128_cbc(&key, &seq_iv, &c2).is_err());
}

#[test]
fn rotated_keys_decrypt_independently() {
    let key1 = *b"aaaaaaaaaaaaaaaa";
    let key2 = *b"bbbbbbbbbbbbbbbb";
    let iv0 = iv_from_media_sequence(0);
    let iv1 = parse_iv("0x00000000000000000000000000000001").unwrap();
    let p0 = b"segment-a";
    let p1 = b"segment-c";
    let c0 = encrypt_aes128_cbc(&key1, &iv0, p0);
    let c1 = encrypt_aes128_cbc(&key2, &iv1, p1);
    assert_eq!(decrypt_aes128_cbc(&key1, &iv0, &c0).unwrap(), p0);
    assert_eq!(decrypt_aes128_cbc(&key2, &iv1, &c1).unwrap(), p1);
    assert!(decrypt_aes128_cbc(&key2, &iv0, &c0).is_err());
}

#[test]
fn iv_hex_roundtrip() {
    let iv = parse_iv("0x0123456789abcdef0123456789abcdef").unwrap();
    assert_eq!(iv_to_hex(&iv), "0x0123456789ABCDEF0123456789ABCDEF");
}
