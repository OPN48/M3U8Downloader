"""Fetch HLS playlists and download Media Segments."""

import os
import queue
import re
import threading
import time
from pathlib import Path
from urllib.parse import unquote, urlparse

from .crypto import decrypt_aes128_cbc, normalize_aes128_key, segment_iv
from .merge import merge_segments
from .parser import (
    MasterPlaylist,
    MediaPlaylist,
    PlaylistError,
    parse_playlist,
    select_best_variant,
)


DEFAULT_USER_AGENT = "M3U8Downloader/1.0"
_STOP = object()


def _requests():
    try:
        import requests
    except ImportError as exc:
        raise ImportError(
            "The 'requests' package is required. "
            "Install dependencies with: pip install -r requirements.txt"
        ) from exc
    return requests


class DownloadError(RuntimeError):
    """Raised when a playlist or segment cannot be downloaded."""


def parse_header_list(header_items):
    headers = {}
    for item in header_items or []:
        if ":" not in item:
            raise DownloadError("invalid header %r; expected 'Name: Value'" % item)
        name, value = item.split(":", 1)
        name = name.strip()
        if not name:
            raise DownloadError("invalid header %r; expected 'Name: Value'" % item)
        headers[name] = value.strip()
    return headers


def build_headers(extra=None):
    headers = {"User-Agent": DEFAULT_USER_AGENT}
    if extra:
        headers.update(extra)
    return headers


def http_get(
    url,
    session=None,
    headers=None,
    timeout=30,
    retries=5,
    byte_range=None,
):
    """GET *url* with retries. Never uses POST."""
    requests = _requests()
    sess = session or requests.Session()
    last_error = None
    attempts = max(0, int(retries)) + 1
    req_headers = dict(headers or {})
    if byte_range is not None:
        start, length = byte_range
        end = start + length - 1
        req_headers["Range"] = "bytes=%d-%d" % (start, end)

    for attempt in range(attempts):
        try:
            response = sess.get(
                url,
                headers=req_headers,
                timeout=timeout,
                allow_redirects=True,
            )
            if response.status_code >= 500 or response.status_code == 429:
                raise DownloadError(
                    "HTTP %s for %s" % (response.status_code, url)
                )
            if byte_range is not None and response.status_code not in (200, 206):
                raise DownloadError(
                    "HTTP %s for ranged GET %s" % (response.status_code, url)
                )
            if byte_range is None and response.status_code >= 400:
                raise DownloadError(
                    "HTTP %s for %s" % (response.status_code, url)
                )
            data = response.content
            if byte_range is not None and response.status_code == 200:
                start, length = byte_range
                data = data[start : start + length]
            return data, response
        except Exception as exc:
            last_error = exc
            if attempt + 1 >= attempts:
                break
            time.sleep(min(2 ** attempt, 8))
    raise DownloadError("GET failed for %s: %s" % (url, last_error)) from last_error


def fetch_playlist_text(url, session=None, headers=None, timeout=30, retries=5):
    data, response = http_get(
        url, session=session, headers=headers, timeout=timeout, retries=retries
    )
    encoding = response.encoding or "utf-8"
    try:
        text = data.decode(encoding)
    except (LookupError, UnicodeDecodeError):
        text = data.decode("utf-8", "replace")
    return text, response.url or url


def resolve_media_playlist(
    url,
    session=None,
    headers=None,
    timeout=30,
    retries=5,
    max_depth=8,
):
    """Fetch *url*, follow nested master playlists, return a MediaPlaylist."""
    current = url
    seen = set()
    for _ in range(max_depth):
        if current in seen:
            raise DownloadError("playlist redirect loop at %s" % current)
        seen.add(current)
        text, final_url = fetch_playlist_text(
            current,
            session=session,
            headers=headers,
            timeout=timeout,
            retries=retries,
        )
        playlist = parse_playlist(text, final_url)
        if isinstance(playlist, MediaPlaylist):
            return playlist
        if not isinstance(playlist, MasterPlaylist):
            raise DownloadError("unexpected playlist type for %s" % current)
        variant = select_best_variant(playlist)
        print(
            "Master playlist: selected BANDWIDTH=%s URI=%s"
            % (variant.bandwidth, variant.uri)
        )
        current = variant.uri
    raise DownloadError("exceeded nested master playlist depth")


def safe_basename(url, fallback="segment"):
    path = urlparse(url).path
    name = unquote(path.rsplit("/", 1)[-1]) if path else ""
    name = name.strip() or fallback
    name = re.sub(r"[^A-Za-z0-9._-]", "_", name)
    return name[:80] or fallback


def segment_filename(index, url, prefix=""):
    base = safe_basename(url)
    if prefix:
        return "%s%05d_%s" % (prefix, index, base)
    return "%05d_%s" % (index, base)


def map_identity(map_info):
    if map_info is None:
        return None
    if map_info.byterange is None:
        return (map_info.uri, None)
    offset = map_info.byterange.offset or 0
    return (map_info.uri, (offset, map_info.byterange.length))


class _KeyCache:
    def __init__(self):
        self._lock = threading.Lock()
        self._keys = {}

    def get(self, uri, fetch_fn):
        with self._lock:
            cached = self._keys.get(uri)
        if cached is not None:
            return cached
        data = fetch_fn(uri)
        key = normalize_aes128_key(data)
        with self._lock:
            self._keys[uri] = key
            return self._keys[uri]


def _write_atomic(path, data):
    path = Path(path)
    tmp = path.with_name(path.name + ".part")
    with open(tmp, "wb") as fh:
        fh.write(data)
        fh.flush()
        os.fsync(fh.fileno())
    os.replace(tmp, path)


def _already_complete(path):
    path = Path(path)
    return path.is_file() and path.stat().st_size > 0


def _decrypt_if_needed(data, key_info, media_sequence, key_cache, fetch_key):
    if key_info is None or not key_info.encrypted:
        return data
    if key_info.method != "AES-128":
        raise PlaylistError(
            "unsupported EXT-X-KEY METHOD=%s" % key_info.method
        )
    key = key_cache.get(key_info.uri, fetch_key)
    iv = segment_iv(key_info.iv, media_sequence)
    return decrypt_aes128_cbc(data, key, iv)


def download_media(
    playlist,
    output_dir,
    threads=5,
    headers=None,
    timeout=30,
    retries=5,
    session=None,
):
    """Download MAP + segments into *output_dir*/segments. Return ordered paths."""
    requests = _requests()
    output_dir = Path(output_dir)
    seg_dir = output_dir / "segments"
    seg_dir.mkdir(parents=True, exist_ok=True)

    headers = build_headers(headers)
    key_cache = _KeyCache()
    thread_local = threading.local()

    def get_session():
        sess = getattr(thread_local, "session", None)
        if sess is None:
            sess = session if session is not None and threads <= 1 else requests.Session()
            thread_local.session = sess
        return sess

    def fetch_bytes(url, byte_range=None):
        data, _ = http_get(
            url,
            session=get_session(),
            headers=headers,
            timeout=timeout,
            retries=retries,
            byte_range=byte_range,
        )
        return data

    def fetch_key(uri):
        return fetch_bytes(uri)

    jobs = []
    merge_paths = []
    map_files = {}

    first_seq_for_map = {}
    for seg in playlist.segments:
        map_id = map_identity(seg.map)
        if map_id is not None:
            first_seq_for_map.setdefault(map_id, seg.media_sequence)

    map_index = 0
    seen_maps = set()
    for seg in playlist.segments:
        map_id = map_identity(seg.map)
        if map_id is None or map_id in seen_maps:
            continue
        seen_maps.add(map_id)
        br = map_id[1]
        filename = segment_filename(map_index, seg.map.uri, prefix="map")
        dest = seg_dir / filename
        map_files[map_id] = dest
        jobs.append(
            {
                "kind": "map",
                "url": seg.map.uri,
                "dest": dest,
                "byterange": br,
                "key": seg.key,
                "media_sequence": first_seq_for_map.get(
                    map_id, playlist.media_sequence
                ),
                "label": "MAP %s" % filename,
            }
        )
        map_index += 1

    for seg in playlist.segments:
        filename = segment_filename(seg.index, seg.uri)
        dest = seg_dir / filename
        jobs.append(
            {
                "kind": "segment",
                "url": seg.uri,
                "dest": dest,
                "byterange": seg.resolved_byterange,
                "key": seg.key,
                "media_sequence": seg.media_sequence,
                "label": "segment %d/%d" % (seg.index + 1, len(playlist.segments)),
            }
        )

    total = len(jobs)
    done = {"n": 0}
    done_lock = threading.Lock()
    errors = []
    err_lock = threading.Lock()

    def worker_job(job):
        dest = Path(job["dest"])
        if _already_complete(dest):
            with done_lock:
                done["n"] += 1
                n = done["n"]
            print("skip existing %s (%d/%d)" % (dest.name, n, total))
            return
        print("GET %s -> %s" % (job["url"], dest.name))
        data = fetch_bytes(job["url"], job["byterange"])
        data = _decrypt_if_needed(
            data, job["key"], job["media_sequence"], key_cache, fetch_key
        )
        _write_atomic(dest, data)
        with done_lock:
            done["n"] += 1
            n = done["n"]
        print("saved %s (%d/%d) %s" % (dest.name, n, total, job["label"]))

    work = queue.Queue()
    for job in jobs:
        work.put(job)

    worker_count = max(1, min(int(threads) or 1, max(1, len(jobs))))

    def worker():
        while True:
            job = work.get()
            try:
                if job is _STOP:
                    return
                worker_job(job)
            except Exception as exc:
                with err_lock:
                    errors.append(exc)
            finally:
                work.task_done()

    workers = []
    for _ in range(worker_count):
        thread = threading.Thread(target=worker, name="hls-download")
        thread.start()
        workers.append(thread)

    work.join()
    for _ in range(worker_count):
        work.put(_STOP)
    for thread in workers:
        thread.join()

    if errors:
        raise DownloadError("download failed: %s" % errors[0]) from errors[0]

    last_map_id = None
    for seg in playlist.segments:
        map_id = map_identity(seg.map)
        if map_id is not None and map_id != last_map_id:
            merge_paths.append(map_files[map_id])
            last_map_id = map_id
        merge_paths.append(seg_dir / segment_filename(seg.index, seg.uri))
    return merge_paths


def download(
    url,
    dlpath="downloads",
    name="new",
    output_type="mp4",
    threads=5,
    headers=None,
    timeout=30,
    retries=5,
):
    """Download an HLS URL and merge the result. Returns the output file path."""
    requests = _requests()
    output_dir = Path(dlpath)
    output_dir.mkdir(parents=True, exist_ok=True)
    session = requests.Session()
    hdrs = headers or {}

    playlist = resolve_media_playlist(
        url,
        session=session,
        headers=build_headers(hdrs),
        timeout=timeout,
        retries=retries,
    )
    if not playlist.has_endlist:
        print(
            "Warning: playlist has no EXT-X-ENDLIST; "
            "downloading the current snapshot only."
        )

    print("Media playlist: %d segments" % len(playlist.segments))
    paths = download_media(
        playlist,
        output_dir,
        threads=threads,
        headers=hdrs,
        timeout=timeout,
        retries=retries,
        session=session,
    )
    result = merge_segments(
        paths,
        output_dir,
        name=name,
        output_type=output_type,
        is_fmp4=playlist.is_fmp4,
    )
    print("Wrote %s" % result)
    return result
