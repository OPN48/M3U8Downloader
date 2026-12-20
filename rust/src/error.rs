use thiserror::Error;

pub type Result<T> = std::result::Result<T, Error>;

#[derive(Debug, Error)]
pub enum Error {
    #[error("playlist is not an M3U8 file (missing #EXTM3U)")]
    NotM3u8,

    #[error("SAMPLE-AES encryption is not supported")]
    SampleAes,

    #[error("invalid playlist: {0}")]
    InvalidPlaylist(String),

    #[error("invalid URL: {0}")]
    InvalidUrl(String),

    #[error("HTTP error for {url}: {message}")]
    Http { url: String, message: String },

    #[error("I/O error: {0}")]
    Io(#[from] std::io::Error),

    #[error("AES-128 key must be 16 bytes, got {0}")]
    InvalidKeyLength(usize),

    #[error("AES-128 decryption failed: {0}")]
    Decrypt(String),

    #[error("invalid IV: {0}")]
    InvalidIv(String),

    #[error("{0}")]
    Message(String),
}
