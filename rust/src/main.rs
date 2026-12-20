use std::path::PathBuf;
use std::time::Duration;

use anyhow::Context;
use clap::Parser;
use m3u8downloader::download::{download_playlist, load_media_playlist};
use m3u8downloader::http::{build_client, parse_header_arg, HttpOptions};
use m3u8downloader::merge::{merge_playlist, output_stem};
use m3u8downloader::urlutil::normalize_input_url;

#[derive(Debug, Parser)]
#[command(
    name = "m3u8downloader",
    about = "Download an HLS/M3U8 playlist and merge the segments"
)]
struct Args {
    /// M3U8 playlist URL (http, https, file://, or a local path)
    #[arg(short = 'u', long = "url", required = true)]
    url: String,

    /// Download directory
    #[arg(short = 'd', long = "dir", default_value = "downloads")]
    dir: PathBuf,

    /// Output file name (extension is chosen automatically)
    #[arg(short = 'n', long = "name", default_value = "new")]
    name: String,

    /// Concurrent download threads
    #[arg(short = 'w', long = "threads", default_value_t = 5)]
    threads: usize,

    /// Extra HTTP header, repeatable: -H "Referer: https://example.com"
    #[arg(short = 'H', long = "header")]
    headers: Vec<String>,

    /// HTTP timeout in seconds
    #[arg(long = "timeout", default_value_t = 30)]
    timeout: u64,

    /// Retry count for failed HTTP requests
    #[arg(long = "retries", default_value_t = 5)]
    retries: u32,
}

fn main() {
    if let Err(err) = run() {
        eprintln!("error: {err:#}");
        std::process::exit(1);
    }
}

fn run() -> anyhow::Result<()> {
    let args = Args::parse();

    let start_url = normalize_input_url(&args.url).context("invalid playlist URL")?;
    let mut headers = Vec::new();
    for raw in &args.headers {
        headers.push(parse_header_arg(raw)?);
    }

    let opts = HttpOptions {
        timeout: Duration::from_secs(args.timeout.max(1)),
        retries: args.retries,
        headers,
    };
    let client = build_client(opts.timeout)?;

    eprintln!("fetching playlist {start_url}");
    let loaded = load_media_playlist(&client, &start_url, &opts)?;
    eprintln!(
        "media playlist: {} segments, media-sequence={}, endlist={}",
        loaded.media.segments.len(),
        loaded.media.media_sequence,
        loaded.media.endlist
    );

    download_playlist(&client, &loaded, &args.dir, args.threads, &opts)?;

    let stem = output_stem(&args.dir, &args.name);
    let merged = merge_playlist(&loaded.media, &args.dir, &stem)?;
    eprintln!("wrote {}", merged.output_path.display());
    Ok(())
}
